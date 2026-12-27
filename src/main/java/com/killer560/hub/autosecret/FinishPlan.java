package com.killer560.hub.autosecret;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Which rooms' secrets to take on the way to 300, weighed on the whole path instead of room by room. The run ends inside its last
 * route, so what that route has over the need costs nothing: one long route kept for the end beats several short ones that fit
 * exactly, and its spare secrets make up for the ones missed on the way. Pure arrays, no game state.
 */
final class FinishPlan {

    /**
     * A room's secret route: its site, the score its secrets give, its crypts (a point each while the bonus counts them), its
     * seconds and how many secrets.
     */
    record Route(int site, double gain, int crypts, double seconds, int secrets) {
    }

    /** {@code in}: per route, taken or not; {@code last}: the route the run ends in (-1: none has anything to spare); all seconds. */
    record Plan(boolean[] in, int last, double seconds) {
    }

    private static final int MAX_ROUNDS = 6;
    /** Time for one plan; the best one so far stands when it runs out. */
    private static final long BUDGET_NANOS = 2_000_000L;
    private static final int WARM_UP_PLANS = 500;

    private final double[] from;
    private final double[][] d;
    private final boolean[] visited;
    private final List<Route> routes;
    /** Score and seconds of the cheapest 0, 1, 2.. parts of the rooms not seen yet. */
    private final double[] hiddenGain;
    private final double[] hiddenSeconds;
    private final double need;
    private final int cryptsLeft;
    /** Every site once; a plan's path is this order without the sites it does not visit. */
    private int[] order;
    private int end;

    private FinishPlan(double[] from, double[][] d, boolean[] visited, List<Route> routes, double[] hiddenGain,
                       double[] hiddenSeconds, double need, int cryptsLeft) {
        this.from = from;
        this.d = d;
        this.visited = visited;
        this.routes = routes;
        this.hiddenGain = hiddenGain;
        this.hiddenSeconds = hiddenSeconds;
        this.need = need;
        this.cryptsLeft = cryptsLeft;
        order = nearestFirst();
    }

    /**
     * The best plan found from {@code start} (a set that covers the need, or all there is) by taking, dropping and swapping routes.
     *
     * @param from          seconds from here to each site
     * @param d             seconds between sites
     * @param visited       sites every plan goes to
     * @param hiddenGain    running totals over the unseen rooms' parts, from 0
     * @param hiddenSeconds the same in seconds
     */
    static Plan best(double[] from, double[][] d, boolean[] visited, List<Route> routes, double[] hiddenGain,
                     double[] hiddenSeconds, double need, int cryptsLeft, boolean[] start) {
        return best(from, d, visited, routes, hiddenGain, hiddenSeconds, need, cryptsLeft, start, System.nanoTime() + BUDGET_NANOS);
    }

    /**
     * Plans a made-up floor on a thread of its own until the search is compiled: cold, the budget can run out before anything
     * better is found, and the first decision of a session keeps the room by room plan.
     */
    static void warmUpAsync() {
        Thread t = new Thread(() -> {
            int n = 18;
            double[] from = new double[n];
            double[][] d = new double[n][n];
            boolean[] visited = new boolean[n];
            boolean[] start = new boolean[n - 4];
            List<Route> routes = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                from[i] = 1 + i % 5 * 0.3;
                visited[i] = i % 4 != 0;
                for (int j = 0; j < n; j++) {
                    d[i][j] = i == j ? 0 : 1 + 0.25 * (Math.abs(i % 5 - j % 5) + Math.abs(i / 5 - j / 5));
                }
                if (i < start.length) {
                    routes.add(new Route(i, 1.5 + i % 6, i % 3 == 0 ? 1 : 0, 1 + i * 7 % 5, 2 + i % 6));
                    start[i] = true;
                }
            }
            for (int k = 0; k < WARM_UP_PLANS; k++) {
                best(from, d, visited, routes, new double[]{0, 1}, new double[]{0, 0.5}, 20 + k % 20, 5, start, Long.MAX_VALUE);
            }
        }, "killer560smod-autopilot-warmup");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static Plan best(double[] from, double[][] d, boolean[] visited, List<Route> routes, double[] hiddenGain,
                             double[] hiddenSeconds, double need, int cryptsLeft, boolean[] start, long until) {
        FinishPlan p = new FinishPlan(from, d, visited, routes, hiddenGain, hiddenSeconds, need, cryptsLeft);
        boolean[] in = start.clone();
        double cost = p.settle(in);
        if (cost == Double.MAX_VALUE) {
            // A start short only by crypts past the cap: every route may still cover, more of them than one round adds.
            Arrays.fill(in, true);
            cost = p.settle(in);
        }
        int n = in.length;
        for (int round = 0; round < MAX_ROUNDS && System.nanoTime() < until; round++) {
            int flipA = -1;
            int flipB = -1;
            double least = cost - 1e-6;
            for (int a = 0; a < n && System.nanoTime() < until; a++) {
                in[a] = !in[a];
                double one = p.cost(in);
                if (one < least) {
                    least = one;
                    flipA = a;
                    flipB = -1;
                }
                for (int b = a + 1; b < n; b++) {
                    if (in[a] == in[b]) {
                        continue;   // both in or both out by now: a taken for b dropped, or the reverse, only
                    }
                    in[b] = !in[b];
                    double two = p.cost(in);
                    if (two < least) {
                        least = two;
                        flipA = a;
                        flipB = b;
                    }
                    in[b] = !in[b];
                }
                in[a] = !in[a];
            }
            if (flipA < 0) {
                break;
            }
            in[flipA] = !in[flipA];
            if (flipB >= 0) {
                in[flipB] = !in[flipB];
            }
            cost = p.settle(in);
        }
        p.cost(in);
        return new Plan(in, p.end, cost);
    }

    /** Seconds of this set on the current order, with the best route to end in ({@link #end}); infinite when it is short of the need. */
    private double cost(boolean[] in) {
        end = -1;
        double gain = 0;
        double work = 0;
        int crypts = 0;
        for (int i = 0; i < in.length; i++) {
            if (in[i]) {
                Route r = routes.get(i);
                gain += r.gain();
                work += r.seconds();
                crypts += r.crypts();
            }
        }
        gain += Math.min(crypts, cryptsLeft);
        int h = 0;
        while (h < hiddenGain.length - 1 && gain + hiddenGain[h] < need - 1e-6) {
            h++;
        }
        double spare = gain + hiddenGain[h] - need;
        if (spare < -1e-6) {
            return Double.MAX_VALUE;
        }
        int[] path = path(stops(in), -1);
        double travel = length(path);
        double best = 0;
        for (int i = 0; i < in.length; i++) {
            Route r = routes.get(i);
            if (!in[i] || r.secrets() < 2 || spare <= 0 || r.gain() <= 0) {
                continue;
            }
            double each = r.gain() / r.secrets();
            double saves = r.seconds() * Math.min(r.secrets() - 1, Math.floor(spare / each + 1e-6)) / r.secrets()
                    - (toEnd(path, r.site()) - travel);
            if (saves > best + 1e-9) {
                best = saves;
                end = i;
            }
        }
        return travel + work + hiddenSeconds[h] - best;
    }

    /** Reorders for this set (up to three rooms moved or turned round while that shortens the path); its cost. */
    private double settle(boolean[] in) {
        double cost = cost(in);
        if (cost == Double.MAX_VALUE) {
            return cost;
        }
        boolean[] stop = stops(in);
        int last = end < 0 ? -1 : routes.get(end).site();
        int[] path = path(stop, last);
        double least = length(path);
        for (int[] found = path; found != null; ) {
            found = null;
            int free = last < 0 ? path.length : path.length - 1;
            for (int i = 0; i < free; i++) {
                for (int len = 1; len <= 3 && i + len <= free; len++) {
                    for (int at = 0; at <= free - len; at++) {
                        for (int turn = 0; turn < Math.min(len, 2); turn++) {
                            int[] t = moved(path, i, len, at, turn == 1);
                            double l = length(t);
                            if (l < least - 1e-6) {
                                least = l;
                                found = t;
                            }
                        }
                    }
                }
            }
            path = found == null ? path : found;
        }
        // The sites this path leaves out go where they would cost least, for the sets tried next.
        List<Integer> all = new ArrayList<>();
        for (int s : path) {
            all.add(s);
        }
        for (int s : order) {
            if (stop[s]) {
                continue;
            }
            int at = 0;
            double detour = Double.MAX_VALUE;
            for (int k = 0; k <= all.size(); k++) {
                double in0 = k == 0 ? from[s] : d[all.get(k - 1)][s];
                double c = k == all.size() ? in0 : in0 + d[s][all.get(k)]
                        - (k == 0 ? from[all.get(k)] : d[all.get(k - 1)][all.get(k)]);
                if (c < detour) {
                    detour = c;
                    at = k;
                }
            }
            all.add(at, s);
        }
        int[] before = order;
        order = all.stream().mapToInt(Integer::intValue).toArray();
        double now = cost(in);
        if (now > cost) {
            order = before;
            now = cost(in);
        }
        return now;
    }

    private boolean[] stops(boolean[] in) {
        boolean[] stop = visited.clone();
        for (int i = 0; i < in.length; i++) {
            stop[routes.get(i).site()] |= in[i];
        }
        return stop;
    }

    /** The order's sites in {@code stop}, with {@code last} (-1: none) moved to the end. */
    private int[] path(boolean[] stop, int last) {
        int[] out = new int[order.length];
        int n = 0;
        for (int s : order) {
            if (stop[s] && s != last) {
                out[n++] = s;
            }
        }
        if (last >= 0) {
            out[n++] = last;
        }
        return Arrays.copyOf(out, n);
    }

    private static int[] moved(int[] a, int i, int len, int at, boolean turned) {
        int[] out = new int[a.length];
        int w = 0;
        for (int r = 0; w < out.length; ) {
            if (w == at) {
                for (int k = 0; k < len; k++) {
                    out[w++] = a[turned ? i + len - 1 - k : i + k];
                }
                continue;
            }
            if (r == i) {
                r += len;
            }
            out[w++] = a[r++];
        }
        return out;
    }

    private double length(int[] path) {
        double t = path.length == 0 ? 0 : from[path[0]];
        for (int i = 1; i < path.length; i++) {
            t += d[path[i - 1]][path[i]];
        }
        return t;
    }

    /** The path's length with {@code site} moved to its end. */
    private double toEnd(int[] path, int site) {
        double t = 0;
        int prev = -1;
        for (int s : path) {
            if (s != site) {
                t += prev < 0 ? from[s] : d[prev][s];
                prev = s;
            }
        }
        return t + (prev < 0 ? from[site] : d[prev][site]);
    }

    private int[] nearestFirst() {
        int n = from.length;
        List<Integer> out = new ArrayList<>();
        boolean[] done = new boolean[n];
        for (int k = 0; k < n; k++) {
            int best = -1;
            int prev = out.isEmpty() ? -1 : out.get(k - 1);
            for (int s = 0; s < n; s++) {
                if (!done[s] && (best < 0 || (prev < 0 ? from[s] : d[prev][s]) < (prev < 0 ? from[best] : d[prev][best]))) {
                    best = s;
                }
            }
            done[best] = true;
            out.add(best);
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }
}
