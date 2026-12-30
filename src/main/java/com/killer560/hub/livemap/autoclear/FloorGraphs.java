package com.killer560.hub.livemap.autoclear;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The floor's two etherwarp graphs and which one a click is planned on.
 *
 * <p>The full graph ({@link WarpGraph}) takes about five seconds to warm up before a click can use it, and a click
 * before that got the room-by-room planner (about 14 warps where the warm graph takes 9). So a second QUICK graph of
 * the same floor (coarser buckets, no partial-occlusion aims) is warmed FIRST, in about half a second, and a click then
 * gets a complete fewest-warp answer on it in a millisecond or two, with a warp or so more. Once the full graph is
 * warm, clicks use it alone. The quick graph follows the full one ({@link WarpGraph#follower}), so it sees every block change.
 *
 * <p>No Minecraft imports: tools/bench/FloorBench runs exactly this policy. Owned by one planner thread.
 */
public final class FloorGraphs {

    public final WarpGraph full;
    /** Null: no quick graph (clicks before the full graph is warm get the cold budget). */
    public final WarpGraph quick;

    /** The quick graph's bucket width (the full graph's is EtherwarpPathfinder.BUCKET, 2). */
    public static final int QUICK_BUCKET = 5;
    /** The quick graph refuses a line stopped anywhere short of the landing without the full aim (cheaper). */
    public static final double QUICK_PARTIAL_FROM = 1.0;

    /** How long a click may spend finishing a re-warm of the full graph after a block change before it searches. */
    public static final long FINISH_WARM_NANOS = 60_000_000L;
    /** How long a click searches a full graph that a block change has made out of date before it waits for the re-warm. */
    public static final long TRY_NANOS = 20_000_000L;
    /** How long a click searches a full graph that has never been warm, with no quick graph to use. */
    public static final long COLD_BUDGET_NANOS = 40_000_000L;
    /** How long a click may spend finishing the quick graph's warm-up (it is about half a second from nothing). */
    public static final long QUICK_FINISH_NANOS = 600_000_000L;

    /** A click's first look at a full graph still without its fields: nearly every find comes well inside it, a miss used to cost the whole 670 ms. */
    public static final long NO_FIELDS_LOOK_NANOS = 150_000_000L;
    /** Set by the caller for one {@link #plan} it can answer another way: a full graph without its fields, or
     *  the finish of a cold quick graph, gets only that first look. */
    public boolean firstLook;
    /** The last {@link #plan} stopped at the first look: its null is no answer. */
    public boolean cutShort;
    /** Set by the caller for a trip to keep: planned as a press would be, on a re-warming full graph too. */
    public boolean forCache;
    /** Set by the caller that has a stored trip to fly: only the quick look at a re-warming full graph for a shorter one. */
    public boolean tripInHand;
    /** The last {@link #plan} left it at that look: the stored trip goes. */
    public boolean keptInHand;
    /** See {@link #plan}: a once-warm full graph with fewer nodes than this times the quick graph's is re-warming most of the floor, not finishing after a change. */
    public static final double KNOWN_RATIO = 1.3;
    /** Set by the caller for one {@link #plan}: no cold try on the full graph after the quick graph found nothing (the press plans it itself). */
    public boolean noColdTry;
    /** Set by the caller for {@link #plan}s nobody is waiting for: they stop finishing a graph, or searching one, as soon as this says a trip is waiting ({@link #gaveWay}). Null: a click. */
    public BooleanSupplier giveWay;
    /** The last {@link #plan} or {@link #settle} stopped for {@link #giveWay}: its null is no answer, ask again. */
    public boolean gaveWay;

    /** Whether the last click on a not-warm full graph took it to know the floor already. */
    public boolean floorKnown;

    public FloorGraphs(WarpGraph full, WarpGraph quick) {
        this.full = full;
        this.quick = quick;
        full.follower = quick;
    }

    /** One warm-up step of about {@code budgetNanos}: the quick graph until warm and its {@link WarpGraph#warmAhead} done, then the full one. True while either has more to do. */
    public boolean warm(EtherSearch.Grid grid, Supplier<EtherSearch.Grid> grids, ExecutorService workers, int threads,
                        double sx, double sy, double sz, long budgetNanos, BooleanSupplier yieldTo) {
        aheadHeld = false;
        if (quick != null && (quick.warm(grid, grids, workers, threads, sx, sy, sz, budgetNanos, yieldTo)
                || ahead(quick, grid, grids, workers, threads, budgetNanos, yieldTo))) {
            return true;
        }
        return full.warm(grid, grids, workers, threads, sx, sy, sz, budgetNanos, yieldTo)
                || ahead(full, grid, grids, workers, threads, budgetNanos, yieldTo) || aheadHeld;
    }

    /** What the ahead passes give way to besides a waiting trip: the trip cache's own searches. Null: only what {@link #warm} is given. */
    public BooleanSupplier aheadYield;
    /** The last {@link #warm} left an ahead pass waiting on {@link #aheadYield}: more to do, but not now. */
    public boolean aheadHeld;

    private boolean ahead(WarpGraph g, EtherSearch.Grid grid, Supplier<EtherSearch.Grid> grids, ExecutorService workers,
                          int threads, long budgetNanos, BooleanSupplier yieldTo) {
        if (g.aheadDone()) {
            return false;
        }
        if (aheadYield != null && aheadYield.getAsBoolean()) {
            aheadHeld = true;
            return false;
        }
        return g.warmAhead(grid, grids, workers, threads, budgetNanos, aheadYield == null ? yieldTo : aheadYield);
    }

    /** Applies the waiting block changes to the graph a search would use, stopping for {@link #giveWay}. False: some are left. */
    public boolean settle(EtherSearch.Grid grid) {
        full.applyChanges(grid, giveWay);
        if (quick != null && !full.warmDone()) {
            quick.applyChanges(grid, giveWay);
        }
        gaveWay = giveWay.getAsBoolean();
        return !gaveWay;
    }

    /** True when the background warm-up has nothing left: both graphs warm and both ahead passes ended. */
    public boolean idle() {
        return warmDone() && full.aheadDone() && (quick == null || quick.aheadDone());
    }

    /** True when neither graph has anything left to work out. */
    public boolean warmDone() {
        return full.warmDone() && (quick == null || quick.warmDone());
    }

    /** The graph the returned path (or the last search) was planned on. */
    public WarpGraph used;
    /** "full", "quick", "full, not warm" (the cold budget) - for the log. */
    public String usedName = "";
    /** The tile goal reached nothing and the exact block was planned instead. */
    public boolean usedExact;
    /** The full graph proved there is no way (closed door, sealed room): nothing else needs trying. */
    public boolean provedNoWay;
    /** The last full-graph search ran out of its budget. */
    public boolean timedOut;
    /** What the last {@link #plan} spent before it searched: applying block changes, and finishing each graph's re-warm. */
    public long nanosChanges;
    public long nanosQuickFinish;
    public long nanosFullFinish;

    /**
     * A click: the fewest warps to {@code goal} (a tile's region or one block); when a tile reaches nothing,
     * {@code exactFallback} (its block) if not null. Null when nothing is found - then {@link #provedNoWay} says
     * whether anything else is worth trying.
     *
     * @param t0      when the click started (its budgets are counted from here)
     * @param timeout the click's whole budget on a warm graph
     */
    public List<EtherSearch.Hop> plan(EtherSearch.Grid grid, Supplier<EtherSearch.Grid> grids,
                                      ExecutorService workers, int threads, EtherSearch.Hop start, WarpGraph.Goal goal,
                                      WarpGraph.Goal exactFallback, long t0, long timeout, int maxWarps) {
        used = full;
        usedName = "full";
        usedExact = false;
        provedNoWay = false;
        timedOut = false;
        floorKnown = false;
        cutShort = false;
        keptInHand = false;
        nanosQuickFinish = 0;
        nanosFullFinish = 0;
        long c0 = System.nanoTime();
        // Changes reported since the last warm-up slice first: until applied warmDone() still says true, and a click
        // right after a door opened would search with stale fields.
        BooleanSupplier stop = giveWay == null ? () -> false : giveWay;
        gaveWay = false;
        full.giveWay = stop;
        if (quick != null) {
            quick.giveWay = stop;
        }
        full.applyChanges(grid, giveWay == null ? WarpGraph.ALWAYS : stop);
        if ((giveWay == null || forCache && fullKnown() > 0) && !full.warmDone() && full.warmedOnce()) {
            // A door just opened or the graph is still re-warming after it: the trip goes now, on the edges as they are.
            List<EtherSearch.Hop> now = full.planNow(grid, start, goal, TRY_NANOS, maxWarps);
            if (now != null) {
                nanosChanges = 0;
                return now;
            }
            if (tripInHand) {
                keptInHand = true;
                return null;
            }
            // Short of knowing the floor, the full graph is searched only if the re-checks change nothing: at the first
            // change the trip goes on the quick one, and the rest are the warm-up's.
            full.applyChanges(grid, quick == null || knowsFloor() ? stop
                    : () -> stop.getAsBoolean() || full.cannotBeWarm());
        }
        nanosChanges = System.nanoTime() - c0;
        if (stop.getAsBoolean()) {
            gaveWay = true;
            return null;
        }
        if (full.warmDone() || quick == null) {
            // Once the floor has been warm it stays mostly known: only a never-warm floor gets the short cold budget.
            boolean warm = full.warmDone() || full.warmedOnce();
            usedName = warm ? "full" : "full, not warm";
            return onFull(grid, start, goal, exactFallback, t0 + (warm ? timeout : Math.min(timeout,
                    COLD_BUDGET_NANOS)), maxWarps);
        }
        // The full graph is not warm. The quick graph is brought up to date first.
        if (!quick.warmDone()) {
            long q0 = System.nanoTime();
            if (giveWay == null && !knowsFloor()) {
                // On the quick graph as it is: finishing it took up to 600 ms on a busy PC, for a path of the same length.
                List<EtherSearch.Hop> now = quick.planNow(grid, start, goal, TRY_NANOS, maxWarps);
                if (now != null) {
                    used = quick;
                    usedName = "quick";
                    return now;
                }
            }
            quick.finishWarm(grid, grids, workers, threads, start.x, start.y, start.z, Math.max(1,
                    Math.min(firstLook ? NO_FIELDS_LOOK_NANOS : QUICK_FINISH_NANOS, t0 + timeout - System.nanoTime())), stop);
            nanosQuickFinish = System.nanoTime() - q0;
            if (firstLook && !quick.warmDone()) {
                // The rest took the whole timeout and left the search nothing: 0.9 s standing for a room by room plan.
                cutShort = true;
                return null;
            }
        }
        // "Has been warm" is not "knows the floor": the last warm can have covered only the sealed entrance or the few
        // hundred landings loaded early. Warm on the whole floor it has about 2.6 times the quick graph's nodes; at
        // half that it is taken to know the floor and only to be re-warming after a change.
        if (stop.getAsBoolean()) {
            gaveWay = true;
            return null;
        }
        floorKnown = quick.warmDone() && knowsFloor();
        if (floorKnown || !quick.warmDone()) {
            // Blocks changed since the floor was warm (a door, a crypt, a puzzle): the changes re-check only the aims near
            // them, so finishing is quick; do it now rather than search without the exact heuristic.
            if (full.warmedOnce()) {
                long f0 = System.nanoTime();
                full.finishWarm(grid, grids, workers, threads, start.x, start.y, start.z, FINISH_WARM_NANOS, stop);
                nanosFullFinish = System.nanoTime() - f0;
            }
            boolean warm = full.warmDone() || full.warmedOnce();
            usedName = warm ? "full" : "full, not warm";
            long deadline = t0 + (warm ? timeout : Math.min(timeout, COLD_BUDGET_NANOS));
            long look = System.nanoTime() + NO_FIELDS_LOOK_NANOS;
            boolean shortLook = firstLook && !full.warmDone() && look < deadline;
            List<EtherSearch.Hop> p = onFull(grid, start, goal, exactFallback, shortLook ? look : deadline, maxWarps);
            if (p == null && full.timedOut && !full.warmDone() && giveWay == null && quick.warmDone()) {
                // Out of time without its fields. The quick graph has its own and answers in milliseconds, a warp or so longer.
                List<EtherSearch.Hop> q = on(quick, grid, start, goal, exactFallback,
                        System.nanoTime() + COLD_BUDGET_NANOS, maxWarps);
                if (q != null) {
                    used = quick;
                    usedName = "quick";
                    return q;
                }
            }
            cutShort = shortLook && p == null && full.timedOut;
            return p;
        }
        // The floor's first warm-up (or a re-warm of most of it): the quick graph.
        used = quick;
        usedName = "quick";
        // (A 25 ms look on the half-warm full graph for a path with fewer warps was measured and dropped: docs/SIM.md.)
        List<EtherSearch.Hop> q = on(quick, grid, start, goal, exactFallback, t0 + timeout, maxWarps);
        if (q == null && !quick.timedOut && System.nanoTime() < t0 + timeout) {
            // Its warm-up pass may have started where it could see nothing of the floor (a sealed entrance); once more from here.
            quick.reseed();
            quick.finishWarm(grid, grids, workers, threads, start.x, start.y, start.z,
                    Math.max(1, Math.min(QUICK_FINISH_NANOS, t0 + timeout - System.nanoTime())), stop);
            if (quick.warmDone()) {
                q = on(quick, grid, start, goal, exactFallback, t0 + timeout, maxWarps);
            }
        }
        if (q != null || noColdTry) {
            return q;
        }
        // Nothing on the quick graph (it has fewer landings; its "no way" proves nothing): the full graph's cold try.
        used = full;
        usedName = "full, not warm";
        return onFull(grid, start, goal, exactFallback, Math.max(System.nanoTime() + COLD_BUDGET_NANOS / 4,
                Math.min(t0 + timeout, System.nanoTime() + COLD_BUDGET_NANOS)), maxWarps);
    }

    /** The full graph's landings once it was warm and has more than the quick one (short of that a look at it mostly finds
     *  nothing in its time), else 0. Any thread. */
    int fullKnown() {
        int n = full.warmedOnce() ? full.nodeCount() : 0;
        return quick == null || n > quick.nodeCount() ? n : 0;
    }

    /** Whether the full graph has been warm on most of the floor. */
    private boolean knowsFloor() {
        return full.warmedOnce() && full.warmedNodes() >= KNOWN_RATIO * quick.nodeCount();
    }

    private List<EtherSearch.Hop> onFull(EtherSearch.Grid grid, EtherSearch.Hop start, WarpGraph.Goal goal,
                                         WarpGraph.Goal exactFallback, long deadline, int maxWarps) {
        List<EtherSearch.Hop> p = on(full, grid, start, goal, exactFallback, deadline, maxWarps);
        provedNoWay = p == null && full.provedNoWay;
        timedOut = full.timedOut;
        return p;
    }

    /** One graph: the goal, then (a tile that reaches nothing, not for lack of time) the fallback block. */
    private List<EtherSearch.Hop> on(WarpGraph g, EtherSearch.Grid grid, EtherSearch.Hop start, WarpGraph.Goal goal,
                                     WarpGraph.Goal exactFallback, long deadline, int maxWarps) {
        usedExact = false;
        List<EtherSearch.Hop> p = g.plan(grid, start, goal, deadline, maxWarps);
        if (p == null && exactFallback != null && !g.timedOut) {
            p = g.plan(grid, start, exactFallback, deadline, maxWarps);
            usedExact = true;
        }
        gaveWay |= p == null && g.gaveWay;
        return p;
    }
}
