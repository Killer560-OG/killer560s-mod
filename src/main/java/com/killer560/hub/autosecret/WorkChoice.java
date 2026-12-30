package com.killer560.hub.autosecret;

import com.killer560.hub.autosecret.AutopilotPlanner.Candidate;
import com.killer560.hub.autosecret.AutopilotPlanner.Choice;
import com.killer560.hub.autosecret.AutopilotPlanner.Kind;
import com.killer560.hub.autosecret.AutopilotPlanner.Travel;
import com.killer560.hub.autosecret.AutopilotPlanner.WorkPlan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Which rooms' secrets are taken, decided by the end of the whole run each way gives. {@link AutopilotPlanner#workPlan} prices a set without
 * the order it is walked in: its set, the one under way, and both with and without a room the run has to end in are planned out and compared.
 */
final class WorkChoice {
    /** Seconds another way has to save on one before it in the list; the plan under way comes first. */
    private static final double SAVES = 0.05;

    private WorkChoice() {
    }

    /** The ways to weigh. {@code before}: the plan under way or null; {@code traps}: the trap rooms that may still be left undone. */
    static List<WorkPlan> ways(WorkPlan now, WorkPlan before, List<Candidate> all, Set<String> traps) {
        List<WorkPlan> out = new ArrayList<>();
        if (before != null && (before.undone() == null || traps.contains(before.undone()))) {
            Set<String> left = new HashSet<>();
            for (Candidate c : all) {
                if (c.kind() == Kind.SECRET && c.gain() > 0 && before.take().contains(c.room())) {
                    left.add(c.room());
                }
            }
            add(out, new WorkPlan(left, before.undone(), left.contains(before.last()) ? before.last() : null, before.why()));
        }
        add(out, now);
        return out;
    }

    /**
     * The best way to get by without one of {@code way}'s routes, the cheapest others in its place; null when they give too little. A set
     * is priced without an order ({@link AutopilotPlanner#secretCost}), so the next best one often ends sooner. {@code whole}: rooms not to swap.
     */
    static WorkPlan swap(WorkPlan way, List<Candidate> all, double need, Set<String> whole, Travel travel) {
        Set<String> visited = new HashSet<>();
        List<Candidate> taken = new ArrayList<>();
        List<Candidate> spare = new ArrayList<>();
        for (Candidate c : all) {
            if (c.gain() > 0 && c.kind() == Kind.SECRET && !whole.contains(c.room())) {
                (way.take().contains(c.room()) ? taken : spare).add(c);
            } else if (c.gain() > 0 && c.kind() != Kind.KEY && c.kind() != Kind.CRYPT && !c.room().equals(way.undone())) {
                visited.add(c.room());
            }
        }
        Map<Candidate, Double> cost = new IdentityHashMap<>();
        for (Candidate c : all) {
            cost.put(c, AutopilotPlanner.secretCost(c, visited, travel));
        }
        spare.sort(Comparator.comparingDouble(c -> cost.get(c) / c.gain()));
        double gives = taken.stream().mapToDouble(Candidate::gain).sum();
        WorkPlan best = null;
        double least = Double.MAX_VALUE;
        for (Candidate out : taken) {
            Set<String> take = new HashSet<>(way.take());
            take.remove(out.room());
            double left = Math.min(need, gives) - gives + out.gain();
            double more = -cost.get(out);
            while (left > 1e-6) {
                Candidate in = null;   // the best for its price, or the cheapest one that covers what is left alone
                double price = 0;
                for (Candidate c : spare) {
                    double p = cost.get(c) * Math.max(1, left / c.gain());
                    if (!take.contains(c.room()) && (in == null || p < price)) {
                        in = c;
                        price = p;
                    }
                }
                if (in == null) {
                    break;
                }
                take.add(in.room());
                more += cost.get(in);
                left -= in.gain();
            }
            if (left <= 1e-6 && more < least) {
                best = new WorkPlan(take, way.undone(), null, "without " + out.room());
                least = more;
            }
        }
        return best;
    }

    static void add(List<WorkPlan> out, WorkPlan way) {
        for (String last : way.last() == null ? new String[]{null} : new String[]{way.last(), null}) {
            if (out.stream().noneMatch(w -> w.take().equals(way.take()) && Objects.equals(w.undone(), way.undone())
                    && Objects.equals(w.last(), last))) {
                out.add(new WorkPlan(way.take(), way.undone(), last, way.why()));
            }
        }
    }

    /**
     * Seconds until 300 by {@code c}: its end, less what of a last route is past the need, and the secrets it is short of from the rooms
     * not seen yet. {@code gives}: the secret score its rooms give, {@code need}: what 300 takes, {@code value}: what a secret gives.
     * A room of {@code whole} (a trap) gives its points only at its end. Endless when all of it is too little.
     */
    static double end(Choice c, double gives, double need, List<Candidate> unseen, Travel travel, double value, Set<String> whole) {
        if (c == null) {
            return Double.MAX_VALUE;
        }
        double end = c.end();
        Candidate last = c.tour().isEmpty() ? c.pick() : c.tour().get(c.tour().size() - 1);
        if (last != null && last.kind() == Kind.SECRET && last.gain() > 0 && !whole.contains(last.room())
                && (c.stops().isEmpty() || c.stops().get(c.stops().size() - 1).equals(last.room()))) {
            double spare = Math.floor((gives - need) / value + 1e-6) * value;   // secrets come one by one
            end -= Math.clamp(spare / last.gain(), 0, 1) * Math.max(0, last.seconds() - Math.max(0, travel.fromHere(last.room())));
        }
        double left = need - gives;
        for (Candidate u : unseen.stream().sorted(Comparator.comparingDouble((Candidate k) -> k.seconds() / k.gain())).toList()) {
            double part = Math.clamp(left / u.gain(), 0, 1);
            end += part * u.seconds();
            left -= part * u.gain();
        }
        return left > 1e-6 ? Double.MAX_VALUE : end;
    }

    /** The first of {@code ways} no other ends sooner than by {@link #SAVES}; {@code now} when none reaches 300. */
    static WorkPlan soonest(List<WorkPlan> ways, WorkPlan now, java.util.function.ToDoubleFunction<WorkPlan> end) {
        WorkPlan best = now;
        double least = Double.MAX_VALUE;
        for (WorkPlan w : ways) {
            double e;
            RunPlan.light = w != ways.get(0);
            try {
                e = end.applyAsDouble(w);
            } finally {
                RunPlan.light = false;
            }
            if (e < least - SAVES) {
                best = w;
                least = e;
            }
        }
        return best;
    }
}
