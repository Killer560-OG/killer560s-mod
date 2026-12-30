package com.killer560.hub.autosecret;

import com.killer560.hub.autoroutes.RouteTimes.Dig;
import com.killer560.hub.autosecret.AutopilotPlanner.Charges;
import com.killer560.hub.autosecret.AutopilotPlanner.Kind;
import com.killer560.hub.autosecret.AutopilotPlanner.Mana;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Orders the stops a run still has by when it ends, with mana and the Dungeon Breaker's charges as stocks that refill: a trip or a
 * clear the mana cannot pay waits for it, and so does a route's breaker node for its charges, while a puzzle, a trap or a wait at a
 * board fills them again. Among orders that end about as soon, points come early. Pure: the tour
 * ({@link AutopilotPlanner#visits}) and what a puzzle's wait goes to ({@link AutopilotPlanner#inWait}).
 */
final class RunPlan {
    /** Share of his most mana that comes back a second (Hypixel: 2.2% in each 20-tick pulse). */
    static final double REGEN = 0.022;
    /** Seconds a run may end later for its points to come a second earlier on average: a plan far ahead is a guess. */
    static final double EARLY = 0.1;
    /** Share of its refill time mana costs even while there is enough of it: what the plan will need is an estimate too. */
    static final double SPARE = 0.3;
    /** Order changes tried before the best so far is taken. */
    private static final int TRIES = 6_000;
    /** Orders the search starts from: from one alone it often ends in an order that no single change betters, yet not the best. */
    private static final int STARTS = 4;
    /** Seconds a new order has to save to replace the one under way: the trips' prices move by tenths from decision to decision. */
    static final double KEEP = 0.5;
    /** The longest trips measured took about this many warps (a tour's end is held by a trip of 1000 s). */
    private static final int MOST_WARPS = 14;

    /**
     * One stop at {@code site}: seconds of work, the mana it uses, its breaker nodes ({@link Dig#at}: seconds into the work), the points it
     * gives; not before {@code gap} seconds after stop {@code after} (-1: from now). Its points count {@code tail} seconds after it,
     * wherever he is by then.
     */
    record Stop(int site, double seconds, double mana, List<Dig> digs, double points, int after, double gap, double tail) {
    }

    /** What an order comes to: when its last stop is done and all points count, the mean second its points come at, seconds waited for mana and for breaker charges, mana used. */
    record Run(double end, double mean, double waited, double charging, double used) {
    }

    /** Seconds an order around the breaker's charges has to save (72 recorded runs: less made more of them slower). */
    private static final double WORTH = 1.0;

    /** What is left of something that comes back at {@code rate} a second, up to {@code max} (0: it never runs out). */
    private static final class Stock {
        final double now;
        final double max;
        double rate;
        /** What comes back a second while nothing is used: his mana refills by the sword held meanwhile. */
        double resting;
        double left;
        double waited;

        Stock(double now, double max, double rate) {
            this.max = max;
            this.now = Math.clamp(now, 0, max);
            this.rate = rate;
            this.resting = rate;
        }

        void start() {
            left = now;
            waited = 0;
        }

        /** {@code seconds} go by that use {@code need} of it: the seconds more they take for what is missing. */
        double use(double seconds, double need) {
            if (max <= 0) {
                return 0;
            }
            double dry = Math.max(0, (need - left - seconds * rate) / resting);
            waited += dry;
            left = Math.min(max, left + seconds * rate + dry * resting - need);
            return dry;
        }

        /** {@code seconds} go by that use none of it. */
        void rest(double seconds) {
            left = Math.min(max, left + seconds * resting);
        }
    }

    private final List<Stop> stops;
    private final double[] from;
    private final double[][] between;
    private final double[] fromMana;
    private final double[][] betweenMana;
    private final Stock mana;
    private Stock charges;
    /** Seconds a point of mana costs while there is enough ({@link #SPARE}). */
    private final double spare;
    private final double points;
    private final double[] done;
    private int tries;

    /** {@code from}, {@code between}: seconds of the trips by site. {@code mana} or {@code charges} null, or with no most known: they never run out. */
    RunPlan(List<Stop> stops, double[] from, double[][] between, Mana mana, Charges charges) {
        this.stops = stops;
        this.from = from;
        this.between = between;
        this.mana = mana == null ? new Stock(0, 0, 0) : new Stock(mana.now(), mana.max(), mana.max() * REGEN);
        this.spare = this.mana.max > 0 ? SPARE / this.mana.rate : 0;
        this.charges = charges == null ? new Stock(0, 0, 0) : new Stock(charges.now(), charges.max(), charges.perSecond());
        this.points = Math.max(1e-9, stops.stream().mapToDouble(Stop::points).sum());
        this.done = new double[stops.size()];
        double warp = mana == null ? 0 : mana.warp();
        this.fromMana = Arrays.stream(from).map(s -> tripMana(s, warp)).toArray();
        this.betweenMana = Arrays.stream(between).map(r -> Arrays.stream(r).map(s -> tripMana(s, warp)).toArray()).toArray(double[][]::new);
    }

    /** Share of the refills that come by the sword while he works (57 to 77% in 14 recorded clears), all of them while he waits. */
    private static final double SWORD_SHARE = 0.6;

    /** {@code perSecond}: the mana that comes back a second by the sword, null when not known. */
    RunPlan resting(Double perSecond) {
        if (perSecond != null && perSecond > mana.rate) {
            mana.resting = perSecond;
            mana.rate += SWORD_SHARE * (perSecond - mana.rate);
        }
        return this;
    }

    /** Mana the warps of a trip of {@code seconds} use ({@link com.killer560.hub.livemap.autoclear.TripPrice#away} the other way round). */
    static double tripMana(double seconds, double warp) {
        return warp * Math.clamp((seconds * 20 - 4) / 1.6, 0, MOST_WARPS);
    }

    /** Warps' worth of mana a second of this work uses (his runs of 12-23 to 12-25: warps and Wither Impacts). A trap's is none. */
    static double warpsPerSecond(Kind kind) {
        return switch (kind) {
            case CLEAR, EXPLORE -> 9;
            case SECRET -> 4.6;
            case PUZZLE -> 0.6;
            default -> 0;
        };
    }

    /** {@code order} run through, or null when a stop comes before the one it waits for. */
    Run run(int[] order) {
        Arrays.fill(done, -1);
        mana.start();
        charges.start();
        double t = 0;
        double last = 0;
        double sum = 0;
        double used = 0;
        int at = -1;
        for (int i : order) {
            Stop s = stops.get(i);
            double open = s.gap();
            if (s.after() >= 0) {
                if (done[s.after()] < 0) {
                    return null;
                }
                open += done[s.after()];
            }
            for (int part = 0; part < 2; part++) {
                double seconds = part == 1 ? s.seconds() : at < 0 ? from[s.site()] : between[at][s.site()];
                double need = part == 1 ? s.mana() : at < 0 ? fromMana[s.site()] : betweenMana[at][s.site()];
                double wait = part == 1 ? Math.max(0, open - t) : 0;
                mana.rest(wait);
                charges.rest(wait);
                double past = 0;
                double held = 0;
                for (Dig d : part == 1 ? s.digs() : List.<Dig>of()) {
                    charges.use(d.at() - past, 0);
                    held += charges.use(0, Math.min(d.blocks(), charges.max));   // a node of more never waits for more than it can hold
                    past = d.at();
                }
                charges.use(seconds - past, 0);
                double dry = mana.use(seconds + held, need);
                charges.use(dry, 0);
                used += need;
                t += wait + seconds + held + dry;
            }
            done[i] = t;
            last = Math.max(last, t + s.tail());
            sum += (t + s.tail()) * s.points();
            at = s.site();
        }
        return new Run(Math.max(t, last), sum / points, mana.waited, charges.waited, used);
    }

    /** What an order costs, in seconds. */
    double cost(int[] order) {
        Run r = run(order);
        return r == null ? Double.MAX_VALUE : r.end() + EARLY * r.mean() + r.used() * spare;
    }

    /** What {@code order} costs at the least, no wait counted: turns down most changes in a fraction of {@link #cost}'s time. */
    private double atLeast(int[] order) {
        double t = 0;
        double sum = 0;
        double used = 0;
        int at = -1;
        for (int i : order) {
            Stop s = stops.get(i);
            t += (at < 0 ? from[s.site()] : between[at][s.site()]) + s.seconds();
            used += (at < 0 ? fromMana[s.site()] : betweenMana[at][s.site()]) + s.mana();
            sum += (t + s.tail()) * s.points();
            at = s.site();
        }
        return t + EARLY * sum / points + used * spare;
    }

    /**
     * The order to go in: the best one with charges never short, unless it waits for them and another order is {@link #WORTH} it. A wait
     * is a guess from estimated times, so a small one is no reason to go another way. {@code kept}: the order under way, or null.
     */
    int[] best(int[] kept) {
        Stock real = charges;
        charges = new Stock(0, 0, 0);
        int[] order = search(kept);
        charges = real;
        if (run(order).charging() <= 0) {
            return order;
        }
        tries = 0;
        int[] other = improve(order);
        return cost(order) - cost(other) > WORTH ? other : order;
    }

    /** The best order found, or {@code kept} unless that one saves {@link #KEEP} on it. */
    private int[] search(int[] kept) {
        tries = 0;
        List<int[]> starts = new ArrayList<>();
        for (int i = 0; i < stops.size(); i++) {
            if (stops.get(i).after() < 0) {
                starts.add(nearest(i));
            }
        }
        starts.sort(Comparator.comparingDouble(this::cost));
        if (kept != null) {
            starts.add(0, kept);
        }
        int[] best = new int[0];
        double bestCost = Double.MAX_VALUE;
        for (int k = 0; k < Math.min(STARTS, starts.size()) && tries < TRIES; k++) {
            int[] order = improve(starts.get(k));
            double c = cost(order);
            if (k == 0 || c < bestCost - 1e-6) {
                best = order;
                bestCost = c;
            }
        }
        return kept != null && cost(kept) < bestCost + KEEP ? kept : best;
    }

    /** The order the search ends in from the nearest stop alone. */
    int[] plain() {
        int near = 0;
        for (int i = 0; i < stops.size(); i++) {
            near = stops.get(i).after() < 0 && from[stops.get(i).site()] < from[stops.get(near).site()] ? i : near;
        }
        tries = 0;
        return improve(nearest(near));
    }

    /** {@code first}, then the nearest stop each time: a start for {@link #improve}. */
    private int[] nearest(int first) {
        int[] order = new int[stops.size()];
        boolean[] in = new boolean[order.length];
        double[] trip = from;
        for (int k = 0; k < order.length; k++) {
            int near = k == 0 ? first : -1;
            for (int i = 0; k > 0 && i < order.length; i++) {
                Stop s = stops.get(i);
                near = !in[i] && (s.after() < 0 || in[s.after()]) && (near < 0 || trip[s.site()] < trip[stops.get(near).site()]) ? i : near;
            }
            order[k] = near;
            in[near] = true;
            trip = between[stops.get(near).site()];
        }
        return order;
    }

    /** The best order found from {@code start} by moving, swapping and turning round stretches of it (counted, never timed). */
    private int[] improve(int[] start) {
        int n = start.length;
        int[] best = start.clone();
        double bestCost = cost(best);
        for (boolean better = true; better && tries < TRIES; ) {
            better = false;
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    for (int way = 0; way < 5; way++) {
                        int[] next = changed(best, i, j, way);
                        if (next == null) {
                            continue;
                        }
                        tries++;
                        if (atLeast(next) >= bestCost) {
                            continue;
                        }
                        double c = cost(next);
                        if (c < bestCost - 1e-6) {
                            best = next;
                            bestCost = c;
                            better = true;
                        }
                    }
                }
            }
        }
        return best;
    }

    /** {@code order} with the 1 to 3 stops from {@code i} put at {@code j} ({@code way} 0-2), i and j swapped (3) or i to j turned round (4); null: no change. */
    private static int[] changed(int[] order, int i, int j, int way) {
        int len = way + 1;
        if (i == j || way < 3 && (i + len > order.length || j + len > order.length) || way >= 3 && i > j) {
            return null;
        }
        int[] out = order.clone();
        if (way == 3) {
            out[i] = order[j];
            out[j] = order[i];
        } else if (way == 4) {
            for (int k = i; k <= j; k++) {
                out[k] = order[i + j - k];
            }
        } else {
            if (i < j) {
                System.arraycopy(order, i + len, out, i, j - i);
            } else {
                System.arraycopy(order, j, out, j + len, i - j);
            }
            System.arraycopy(order, i, out, j, len);
        }
        return out;
    }
}
