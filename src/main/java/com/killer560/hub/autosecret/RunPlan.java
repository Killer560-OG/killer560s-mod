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
    static final double EARLY = 0.04;
    /** {@link #EARLY} of a plan whose routes break more blocks than he has charges: other work done first is sure, the wait is a guess. */
    private static final double EARLY_SHORT = 0.1;
    /**
     * Plans as it did before whole plans were weighed against each other: points early count more, an insta clear is no part of the order, and
     * a plan under way gives way to a better one that ends later. {@link Playout} plays that way out as one more option.
     */
    static boolean asBefore;
    /** Share of its refill time mana costs even while there is enough of it: what the plan will need is an estimate too. */
    static final double SPARE = 0.3;
    /** Order changes tried before the best so far is taken. */
    private final int most = asBefore ? 6_000 : 4_000;
    /** Orders the search starts from: from one alone it often ends in an order that no single change betters, yet not the best. */
    private final int starts = asBefore ? 4 : 3;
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

    /** A run at one place of its order: {@link #run}'s own sums there. */
    private static final class Mark {
        double t;
        double last;
        double sum;
        double used;
        long been;
        double mana;
        double manaWaited;
        double charges;
        double chargesWaited;
        /** The stops after it, no wait counted: their seconds and mana, their points and the sum of the seconds from here each comes at. */
        double restSeconds;
        double restMana;
        double restPoints;
        double restSum;
    }

    /** What an order comes to: when its last stop is done and all points count, the mean second its points come at, seconds waited for mana and for breaker charges, mana used. */
    record Run(double end, double mean, double waited, double charging, double used) {
    }

    /** Seconds an order around the breaker's charges has to save (72 recorded runs: less made more of them slower). */
    private static final double WORTH = 1.0;

    /** What is left of something that comes back at {@code rate} a second, up to {@code max} (0: it never runs out). */
    static final class Stock {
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

        Stock copy() {
            Stock s = new Stock(now, max, rate);
            s.resting = resting;
            s.left = left;
            s.waited = waited;
            return s;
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

    /**
     * Allow Insta Clearing: what the clear at each site saves, in seconds and mana, when no site of {@code near} (a bit each: the rooms next
     * door, whose visit shows it on the map) comes before it.
     */
    record Insta(double[] seconds, double[] mana, long[] near) {
        /** Whether the clear at {@code site} is credited after the sites of {@code been}. */
        boolean at(int site, long been) {
            return seconds[site] > 0 && (near[site] & been) == 0;
        }
    }

    /** Another whole plan stands already: this one is searched from its best start alone, without the plain order. */
    static boolean light;
    private Insta insta;
    private final Stop[] stops;
    private final Dig[][] digs;
    private final double[] from;
    private final double[][] between;
    private final double[] fromMana;
    private final double[][] betweenMana;
    final Stock mana;
    Stock charges;
    private final double early;
    /** Seconds a point of mana costs while there is enough ({@link #SPARE}). */
    private final double spare;
    private final double points;
    private final double[] done;
    private static final Dig[] NONE = {};
    /** An order as far as each of its stops ({@link #run(int[], int, boolean)}): what a change further on need not work out again. */
    private final Mark[] marks;
    private int tries;

    /** {@code from}, {@code between}: seconds of the trips by site. {@code mana} or {@code charges} null, or with no most known: they never run out. */
    RunPlan(List<Stop> stops, double[] from, double[][] between, Mana mana, Charges charges) {
        this.stops = stops.toArray(Stop[]::new);
        this.digs = stops.stream().map(s -> s.digs().toArray(Dig[]::new)).toArray(Dig[][]::new);
        this.from = from;
        this.between = between;
        this.mana = mana == null ? new Stock(0, 0, 0) : new Stock(mana.now(), mana.max(), mana.max() * REGEN);
        this.spare = this.mana.max > 0 ? SPARE / this.mana.rate : 0;
        this.charges = charges == null ? new Stock(0, 0, 0) : new Stock(charges.now(), charges.max(), charges.perSecond());
        this.early = asBefore || this.charges.max > 0 && Arrays.stream(digs).flatMap(Arrays::stream).mapToInt(Dig::blocks).sum() > this.charges.now
                ? EARLY_SHORT : EARLY;
        this.points = Math.max(1e-9, stops.stream().mapToDouble(Stop::points).sum());
        this.done = new double[stops.size()];
        this.marks = new Mark[stops.size() + 1];
        Arrays.setAll(marks, i -> new Mark());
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

    RunPlan insta(Insta credits) {
        insta = credits;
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
        return run(order, 0, order.length, Double.MAX_VALUE, false);
    }

    /**
     * {@link #run(int[])} of an order whose stops before {@code first} and from {@code same} on are those of the one last marked, null when it
     * is sure to cost {@code most}; {@code mark}: marks this one.
     */
    private Run run(int[] order, int first, int same, double most, boolean mark) {
        Arrays.fill(done, -1);
        for (int k = 0; k < first; k++) {
            done[order[k]] = marks[k + 1].t;
        }
        double t = 0;
        double last = 0;
        double sum = 0;
        double used = 0;
        long been = 0;
        if (first == 0) {
            mana.start();
            charges.start();
        } else {
            Mark m = marks[first];
            t = m.t;
            last = m.last;
            sum = m.sum;
            used = m.used;
            been = m.been;
            mana.left = m.mana;
            mana.waited = m.manaWaited;
            charges.left = m.charges;
            charges.waited = m.chargesWaited;
        }
        int at = first == 0 ? -1 : stops[order[first - 1]].site();
        for (int k = first; k < order.length; k++) {
            int i = order[k];
            Stop s = stops[i];
            boolean flips = insta != null && insta.at(s.site(), been);
            been |= 1L << s.site();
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
                double past = 0;
                if (flips && part == 1) {   // off the start: the room's digs come after its clear
                    past = insta.seconds()[s.site()];
                    seconds -= past;
                    need -= insta.mana()[s.site()];
                }
                double cut = past;
                double wait = part == 1 ? Math.max(0, open - t) : 0;
                mana.rest(wait);
                charges.rest(wait);
                double held = 0;
                for (Dig d : part == 1 ? digs[i] : NONE) {
                    charges.use(d.at() - past, 0);
                    held += charges.use(0, Math.min(d.blocks(), charges.max));   // a node of more never waits for more than it can hold
                    past = d.at();
                }
                charges.use(seconds + cut - past, 0);
                double dry = mana.use(seconds + held, need);
                charges.use(dry, 0);
                used += need;
                t += wait + seconds + held + dry;
            }
            done[i] = t;
            last = Math.max(last, t + s.tail());
            sum += (t + s.tail()) * s.points();
            at = s.site();
            if (k >= same && atLeast(marks[k + 1], t, sum, used) >= most) {
                return null;
            }
            if (mark) {
                Mark m = marks[k + 1];
                m.t = t;
                m.last = last;
                m.sum = sum;
                m.used = used;
                m.been = been;
                m.mana = mana.left;
                m.manaWaited = mana.waited;
                m.charges = charges.left;
                m.chargesWaited = charges.waited;
            }
        }
        if (mark) {
            markRest(order);
        }
        return new Run(Math.max(t, last), sum / points, mana.waited, charges.waited, used);
    }

    /** What an order costs, in seconds. */
    double cost(int[] order) {
        return cost(run(order));
    }

    private double cost(Run r) {
        return r == null ? Double.MAX_VALUE : r.end() + early * r.mean() + r.used() * spare;
    }

    /** What an order costs at the least that is {@code t} seconds in at the place of {@code m} and goes on as the one marked. */
    private double atLeast(Mark m, double t, double sum, double used) {
        return t + m.restSeconds + early * (sum + t * m.restPoints + m.restSum) / points + (used + m.restMana) * spare;
    }

    private void markRest(int[] order) {
        Mark end = marks[order.length];
        end.restSeconds = end.restMana = end.restPoints = end.restSum = 0;
        for (int k = order.length - 1; k > 0; k--) {
            Stop s = stops[order[k]];
            int at = stops[order[k - 1]].site();
            Mark m = marks[k];
            Mark next = marks[k + 1];
            boolean flips = insta != null && insta.at(s.site(), m.been);
            double seconds = between[at][s.site()] + s.seconds() - (flips ? insta.seconds()[s.site()] : 0);
            m.restSeconds = seconds + next.restSeconds;
            m.restMana = betweenMana[at][s.site()] + s.mana() - (flips ? insta.mana()[s.site()] : 0) + next.restMana;
            m.restPoints = s.points() + next.restPoints;
            m.restSum = (seconds + s.tail()) * s.points() + seconds * next.restPoints + next.restSum;
        }
    }

    /**
     * What {@code order} costs at the least, no wait counted from {@code first} on: turns down most changes in a fraction of {@link #cost}'s
     * time. Its stops before {@code first} and from {@code same} on are those of the order marked.
     */
    private double atLeast(int[] order, int first, int same) {
        Mark m = marks[first];
        double t = m.t;
        double sum = m.sum;
        double used = m.used;
        int at = first == 0 ? -1 : stops[order[first - 1]].site();
        long been = m.been;
        int to = Math.min(same + 1, order.length);
        for (int k = first; k < to; k++) {
            Stop s = stops[order[k]];
            t += (at < 0 ? from[s.site()] : between[at][s.site()]) + s.seconds();
            used += (at < 0 ? fromMana[s.site()] : betweenMana[at][s.site()]) + s.mana();
            if (insta != null) {
                if (insta.at(s.site(), been)) {
                    t -= insta.seconds()[s.site()];
                    used -= insta.mana()[s.site()];
                }
                been |= 1L << s.site();
            }
            sum += (t + s.tail()) * s.points();
            at = s.site();
        }
        return atLeast(marks[to], t, sum, used);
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
        if (!asBefore && kept != null && cost(kept) < cost(order)) {
            order = kept;
        }
        tries = 0;
        int[] other = improve(order);
        return cost(order) - cost(other) > WORTH ? other : order;
    }

    /** The best order found, or {@code kept} unless that one saves {@link #KEEP} on it and ends no later. */
    private int[] search(int[] kept) {
        tries = 0;
        List<int[]> starts = new ArrayList<>();
        for (int i = 0; i < stops.length; i++) {
            if (stops[i].after() < 0) {
                starts.add(nearest(i));
            }
        }
        starts.sort(Comparator.comparingDouble(this::cost));
        if (kept != null) {
            starts.add(0, kept);
        }
        int[] best = new int[0];
        double bestCost = Double.MAX_VALUE;
        for (int k = 0; k < Math.min(light ? 1 : this.starts, starts.size()) && tries < most; k++) {
            int[] order = improve(starts.get(k));
            double c = cost(order);
            if (k == 0 || c < bestCost - 1e-6) {
                best = order;
                bestCost = c;
            }
        }
        return kept != null && (cost(kept) < bestCost + KEEP || !asBefore && run(kept).end() < run(best).end()) ? kept : best;
    }

    /** The order the search ends in from the nearest stop alone. */
    int[] plain() {
        int near = 0;
        for (int i = 0; i < stops.length; i++) {
            near = stops[i].after() < 0 && from[stops[i].site()] < from[stops[near].site()] ? i : near;
        }
        tries = 0;
        return improve(nearest(near));
    }

    /** {@code first}, then the nearest stop each time: a start for {@link #improve}. */
    private int[] nearest(int first) {
        int[] order = new int[stops.length];
        boolean[] in = new boolean[order.length];
        double[] trip = from;
        for (int k = 0; k < order.length; k++) {
            int near = k == 0 ? first : -1;
            for (int i = 0; k > 0 && i < order.length; i++) {
                Stop s = stops[i];
                near = !in[i] && (s.after() < 0 || in[s.after()]) && (near < 0 || trip[s.site()] < trip[stops[near].site()]) ? i : near;
            }
            order[k] = near;
            in[near] = true;
            trip = between[stops[near].site()];
        }
        return order;
    }

    /** The best order found from {@code start} by moving, swapping and turning round stretches of it (counted, never timed). */
    private int[] improve(int[] start) {
        int n = start.length;
        int[] best = start.clone();
        int[] next = new int[n];
        double bestCost = cost(run(best, 0, n, Double.MAX_VALUE, true));
        for (boolean better = true; better && tries < most; ) {
            better = false;
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    for (int way = 0; way < 5; way++) {
                        if (!changed(best, next, i, j, way)) {
                            continue;
                        }
                        tries++;
                        int first = Math.min(i, j);
                        int same = Math.max(i, j) + (way < 3 ? way + 1 : 1);
                        if (atLeast(next, first, same) >= bestCost) {
                            continue;
                        }
                        double c = cost(run(next, first, same, bestCost, false));
                        if (c < bestCost - 1e-6) {
                            int[] was = best;
                            best = next;
                            next = was;
                            run(best, first, n, Double.MAX_VALUE, true);
                            bestCost = c;
                            better = true;
                        }
                    }
                }
            }
        }
        return best;
    }

    /** {@code out}: {@code order} with the 1 to 3 stops from {@code i} put at {@code j} ({@code way} 0-2), i and j swapped (3) or i to j turned round (4); false: no change. */
    private static boolean changed(int[] order, int[] out, int i, int j, int way) {
        int len = way + 1;
        if (i == j || way < 3 && (i + len > order.length || j + len > order.length) || way >= 3 && i > j) {
            return false;
        }
        System.arraycopy(order, 0, out, 0, order.length);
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
        return true;
    }
}
