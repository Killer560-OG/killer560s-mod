package com.killer560.hub.autosecret;

import com.killer560.hub.autosecret.AutopilotPlanner.Kind;
import com.killer560.hub.autosecret.AutopilotPlanner.Mana;

import java.util.Arrays;
import java.util.List;

/**
 * Orders the stops a run still has by when it ends, with mana as a stock that refills: a trip or a clear the stock cannot pay
 * waits for it, while a puzzle, a trap or a wait at a board fills it again. Among orders that end about as soon, points come
 * early. Pure: the tour ({@link AutopilotPlanner#visits}) and what a puzzle's wait goes to ({@link AutopilotPlanner#inWait}).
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
    /** The longest trips measured took about this many warps (a tour's end is held by a trip of 1000 s). */
    private static final int MOST_WARPS = 14;

    /** One stop at {@code site}: seconds of work, the mana it uses, the points it gives; not before {@code gap} seconds after stop {@code after} (-1: from now). */
    record Stop(int site, double seconds, double mana, double points, int after, double gap) {
    }

    /** What an order comes to: when its last stop is done, the mean second its points come at, seconds waited for mana, mana used and left. */
    record Run(double end, double mean, double waited, double used, double left) {
    }

    private final List<Stop> stops;
    private final double[] from;
    private final double[][] between;
    private final double[] fromMana;
    private final double[][] betweenMana;
    private final double mana;
    private final double max;
    private final double regen;
    private final double points;
    private final double[] done;

    /** {@code from}, {@code between}: seconds of the trips by site. {@code mana} null, or with no most known: it never runs out. */
    RunPlan(List<Stop> stops, double[] from, double[][] between, Mana mana) {
        this.stops = stops;
        this.from = from;
        this.between = between;
        this.max = mana == null ? 0 : mana.max();
        this.mana = mana == null ? 0 : Math.clamp(mana.now(), 0, max);
        this.regen = max * REGEN;
        this.points = Math.max(1e-9, stops.stream().mapToDouble(Stop::points).sum());
        this.done = new double[stops.size()];
        double warp = mana == null ? 0 : mana.warp();
        this.fromMana = Arrays.stream(from).map(s -> tripMana(s, warp)).toArray();
        this.betweenMana = Arrays.stream(between).map(r -> Arrays.stream(r).map(s -> tripMana(s, warp)).toArray()).toArray(double[][]::new);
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
        double t = 0;
        double left = mana;
        double sum = 0;
        double waited = 0;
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
                if (max > 0) {
                    left = Math.min(max, left + wait * regen);
                    double dry = Math.max(0, (need - left) / regen - seconds);
                    waited += dry;
                    seconds += dry;
                    left = Math.min(max, left + seconds * regen - need);
                    used += need;
                }
                t += wait + seconds;
            }
            done[i] = t;
            sum += t * s.points();
            at = s.site();
        }
        return new Run(t, sum / points, waited, used, left);
    }

    /** What an order costs, in seconds. */
    double cost(int[] order) {
        Run r = run(order);
        return r == null ? Double.MAX_VALUE : r.end() + EARLY * r.mean() + (max > 0 ? SPARE * r.used() / regen : 0);
    }

    /** The nearest stop next, each time: a start for {@link #improve} as good as the least travel search's, in a fraction of its time. */
    int[] nearest() {
        int[] order = new int[stops.size()];
        boolean[] in = new boolean[order.length];
        double[] trip = from;
        for (int k = 0; k < order.length; k++) {
            int near = -1;
            for (int i = 0; i < order.length; i++) {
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
    int[] improve(int[] start) {
        int n = start.length;
        int[] best = start.clone();
        double bestCost = cost(best);
        int tries = 0;
        for (boolean better = true; better && tries < TRIES; ) {
            better = false;
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    for (int way = 0; way < 5; way++) {
                        int[] next = changed(best, i, j, way);
                        if (next == null) {
                            continue;
                        }
                        double c = cost(next);
                        tries++;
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
