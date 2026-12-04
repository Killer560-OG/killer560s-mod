package com.killer560.hub.livemap.autoclear;

import com.killer560.hub.livemap.DungeonLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Etherwarp paths for the Interactive Map and the Etherwarp Hopper.
 *
 * <p><b>Dungeon clicks</b> ({@link #findDungeonPath}, {@link #findDungeonPathToTile}) search the whole floor as one
 * graph by the number of warps ({@link WarpGraph}), kept between clicks, warmed in the background while he is in a
 * dungeon ({@link #tickWarm}) and told about block changes by {@link LevelEtherGrid}. killer560 (2026-10-04): "it is
 * taking a lot of warps and taking like 40ms [...] prioritize using as few warps as physically possible." His log
 * had "11 leg(s) ... total 94.02 ms, 40 warp(s)" from the room-by-room planner this replaced; on
 * {@code tools/bench/FloorBench} (whole sim-style floors of the shipped captures) the graph takes 40% fewer warps
 * than that planner and a warm click a median of under a millisecond - see docs/SIM.md for the numbers and the
 * method. The room-by-room planner ({@link #legacyDungeonPath}: the {@code findDungeonPath}, one weighted-A*
 * leg per room along {@link DungeonMapPathfinder}'s route) is kept as the fallback for when the graph finds nothing,
 * so no click that used to find a path stops finding one.
 *
 * <p><b>Single searches</b> ({@link #findPath}, the Etherwarp Hopper) are the {@code EtherwarpPathfinder} in
 * behavior - A* whose moves are etherwarp rays from a fixed yaw/pitch fan, then {@code smoothPath} - over
 * {@link EtherSearch} and a byte-per-block {@link LevelEtherGrid}.
 */
public final class EtherwarpPathfinder {

    /** INFO lines are dropped while the planner thread precomputes trips ({@link #planForCache}): one per search. */
    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.mutedWhen(
            com.killer560.hub.util.ModLog.get("killer560smod-livemap"), EtherwarpPathfinder::precomputing);

    private EtherwarpPathfinder() {
    }

    /** Set on the planner thread for the length of one {@link #planForCache}. */
    private static final ThreadLocal<boolean[]> PRECOMPUTE = ThreadLocal.withInitial(() -> new boolean[1]);

    private static boolean precomputing() {
        return PRECOMPUTE.get()[0];
    }

    /** What {@link #planForCache} found: the hops, whether the full floor graph planned them (not the quick one), and
     *  whether the last hop lands ON {@code to} (a block goal; a tile goal: in the tile). */
    public record CachePlan(List<Node> path, boolean onFull, boolean onGoal, BlockPos lastLanding) {
    }

    /**
     * Planner thread. The plan a map press for this goal would get from the floor graph right now - the same search
     * ({@link #findDungeonPath} / {@link #findDungeonPathToTile}) - for TripCache to keep, but never the expensive
     * fallbacks: when the graph has nothing (or only lands NEAR an exact goal) it answers null, and a press for that
     * goal plans for itself as before. No INFO lines.
     */
    public static CachePlan planForCache(Vec3 from, BlockPos to, int tileIdx, PathConfig cfg, double dist,
                                         DungeonLayout layout, boolean exact) {
        boolean[] flag = PRECOMPUTE.get();
        flag[0] = true;
        lastPlanOnFull = false;
        lastPlanNear = false;
        try {
            List<Node> path = planFloor(from, to, tileIdx, cfg, dist, layout, exact, MAP_EXACT_NANOS, false);
            if (path == null || path.isEmpty() || lastPlanNear && tileIdx < 0 && exact) {
                return null;
            }
            // Where the last hop lands, cast exactly as the plan was checked (the next hop's block for the others).
            Level level = Minecraft.getInstance().level;
            if (level == null) {
                return null;
            }
            Node n = path.get(path.size() - 1);
            EtherSearch es = new EtherSearch(new LevelEtherGrid(level));
            double[] look = new double[3];
            EtherSearch.look(n.yaw, n.pitch, look);
            double ey = n.y + EtherSearch.SNEAK_EYE;
            int r = es.cast(n.x, ey, n.z, n.x + look[0] * dist, ey + look[1] * dist, n.z + look[2] * dist);
            if (r != EtherSearch.LANDS) {
                return null;
            }
            BlockPos last = new BlockPos(es.hitX, es.hitY, es.hitZ);
            return new CachePlan(List.copyOf(path), lastPlanOnFull, !lastPlanNear && (tileIdx >= 0 || last.equals(to)),
                    last);
        } finally {
            flag[0] = false;
        }
    }

    /**
     * Client thread: whether a floor-graph search now takes milliseconds and needs nothing finished first - the quick
     * graph warm (and the full one not re-warming after a change, which a search would finish inside itself), no block
     * change waiting to be applied. TripCache asks this before it queues anything on the planner thread.
     */
    public static boolean searchReady(double range) {
        FloorGraphs g = graph;
        if (g == null || graphLevel != Minecraft.getInstance().level || graphRange != range
                || LevelEtherGrid.hasPendingChanges()) {
            return false;
        }
        if (g.full.warmDone()) {
            return true;
        }
        // FloorGraphs.plan's own rule: a full graph that once warmed on the whole floor ("knows the floor") is re-warming
        // after a change and a search would finish that first; one that only ever warmed a corner (the sealed entrance
        // before the gate opens) is not used at all - the quick graph plans, in milliseconds.
        if (g.quick == null || !g.quick.warmDone()) {
            return false;
        }
        boolean known = g.full.warmedOnce() && g.full.warmedNodes() >= FloorGraphs.KNOWN_RATIO * g.quick.nodeCount();
        return !known;
    }

    /** {@link #searchReady(double)} on the range the floor graph was built for. */
    public static boolean searchReady() {
        return searchReady(graphRange);
    }

    /** Whether the full floor graph is warm (a quick-graph plan is worth planning again once it is). Any thread. */
    public static boolean fullWarm() {
        FloorGraphs g = graph;
        return g != null && graphLevel == Minecraft.getInstance().level && g.full.warmDone();
    }

    /** Planner thread, for {@link #planForCache}: the last plan was the full graph's, and it only landed near its goal. */
    private static boolean lastPlanOnFull;
    private static boolean lastPlanNear;
    /** Planner thread, for {@link #tourWarps}: the last graph-only plan found nothing and the full graph proved no way. */
    private static boolean lastNoWay;

    /** {@link #tourWarps}: the graph had no answer in its budget (the caller's estimate stands). */
    public static final int TOUR_UNKNOWN = -1;
    /** {@link #tourWarps}: the warm full graph proved nothing reaches it. */
    public static final int TOUR_NO_WAY = -2;

    /**
     * Planner thread. The warps of a trip for a room order (RoomTour): the floor graph's plan only, as
     * {@link #planForCache}, never the fallbacks (the room search, room by room), so one search holds the planner thread
     * for about {@code cfg.timeout()} at most and a trip of the map's own (a correction's replan) never waits long
     * behind it. {@link #TOUR_UNKNOWN} or {@link #TOUR_NO_WAY} when there is no plan.
     */
    public static int tourWarps(Vec3 from, BlockPos to, int tileIdx, PathConfig cfg, double dist, DungeonLayout layout) {
        boolean[] flag = PRECOMPUTE.get();
        flag[0] = true;
        lastNoWay = false;
        try {
            List<Node> path = planFloor(from, to, tileIdx, cfg, dist, layout, false, MAP_EXACT_NANOS, false);
            return path != null ? path.size() : lastNoWay ? TOUR_NO_WAY : TOUR_UNKNOWN;
        } finally {
            flag[0] = false;
        }
    }

    /** The reference {@code PathConfig}. {@code timeout} is milliseconds for the whole search. */
    public record PathConfig(float yawStep, float pitchStep, double hWeight, long timeout) {
    }

    /** The reference {@code TeleportPathNode}: where he stands, the block under him, and the aim used FROM here. */
    public static final class Node {
        public final double x;
        public final double y;
        public final double z;
        public final BlockPos pos;
        public final float yaw;
        public final float pitch;

        Node(double x, double y, double z, BlockPos pos, float yaw, float pitch) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.pos = pos;
            this.yaw = yaw;
            this.pitch = pitch;
        }

        public Vec3 vec() {
            return new Vec3(x, y, z);
        }
    }

    /** The reference {@code findPath}: a single search, no room chaining. {@code layout} is unused and may be null. */
    public static List<Node> findPath(Vec3 from, BlockPos to, PathConfig cfg, double dist, boolean withLast,
                                      DungeonLayout layout) {
        Level level = Minecraft.getInstance().level;
        if (level == null) {
            return null;
        }
        LevelEtherGrid grid = new LevelEtherGrid(level);
        EtherSearch search = new EtherSearch(grid);
        if (!search.etherwarpable(to.getX(), to.getY(), to.getZ())) {
            return null;
        }
        long deadline = System.nanoTime() + cfg.timeout() * 1_000_000L;
        EtherSearch.Leg leg = leg(cfg, dist, deadline);
        leg.goalX = to.getX();
        leg.goalY = to.getY();
        leg.goalZ = to.getZ();
        leg.directRadiusSq = 0;
        leg.isGoal = (x, y, z) -> x == to.getX() && y == to.getY() && z == to.getZ();
        leg.landingOk = coverTest(grid, level);
        List<EtherSearch.Hop> path = search.searchLeg(startHop(from), leg);
        return path == null ? null : toNodes(search.smooth(path, dist, withLast));
    }

    /**
     * Whether {@link #findPath}'s one-room search finds a warp chain from {@code from} onto {@code to} within
     * {@code budgetMs}: TRUE, FALSE when it searched everything it could reach and found none, null when it ran out of
     * time or {@code to} is no landing (unknown). Auto Clear's way-out check for a landing (acquizlate3-1123).
     */
    public static Boolean chainExists(Vec3 from, BlockPos to, PathConfig cfg, double dist, long budgetMs) {
        ChainProbe p = ChainProbe.start(from, to, cfg, dist);
        return p == null ? null : p.step(budgetMs);
    }

    /**
     * {@link #chainExists} spread over ticks: each {@link #step} searches for a slice and carries on where the last one
     * stopped (Auto Clear's way-out check). Started on the client thread; then one other thread may step it (its own grid).
     */
    public static final class ChainProbe {
        private final EtherSearch search;
        private final EtherSearch.Leg leg;
        private final Vec3 from;
        private boolean begun;

        private ChainProbe(EtherSearch search, EtherSearch.Leg leg, Vec3 from) {
            this.search = search;
            this.leg = leg;
            this.from = from;
        }

        /** A probe, or null when there is no level or {@code to} is no landing (unknown). */
        public static ChainProbe start(Vec3 from, BlockPos to, PathConfig cfg, double dist) {
            Level level = Minecraft.getInstance().level;
            if (level == null) {
                return null;
            }
            LevelEtherGrid grid = new LevelEtherGrid(level);
            EtherSearch search = new EtherSearch(grid);
            if (!search.etherwarpable(to.getX(), to.getY(), to.getZ())) {
                return null;
            }
            EtherSearch.Leg leg = leg(cfg, dist, 0);
            leg.goalX = to.getX();
            leg.goalY = to.getY();
            leg.goalZ = to.getZ();
            leg.directRadiusSq = 0;
            leg.isGoal = (x, y, z) -> x == to.getX() && y == to.getY() && z == to.getZ();
            leg.landingOk = coverTest(grid, level);
            return new ChainProbe(search, leg, from);
        }

        /** Searches up to {@code sliceNs} more: TRUE a chain exists, FALSE none (all reachable searched), null not yet. */
        public Boolean step(long sliceNs) {
            leg.deadlineNanos = System.nanoTime() + sliceNs;
            boolean found = begun ? search.resumeLeg(leg) != null
                    : search.searchLeg(startHop(from), leg) != null;
            begun = true;
            return found ? Boolean.TRUE : search.pending() ? null : Boolean.FALSE;
        }
    }

    /**
     * Fewest warps to one block, over the whole floor at once ({@link WarpGraph}). When the graph finds nothing
     * (or the floor is not warm yet and the search runs out of its short budget) the old room-by-room legs run
     * instead, so nothing that used to find a path stops finding one.
     */
    public static List<Node> findDungeonPath(Vec3 from, BlockPos to, PathConfig cfg, double dist,
                                             DungeonLayout layout) {
        return planFloor(from, to, -1, cfg, dist, layout, false, MAP_EXACT_NANOS, false);
    }

    /**
     * Whether the planner would pick {@code pos} as a landing of its own: solid, with standing room over it, and not a
     * bottom slab or any other block he would drop half a block from (the landing blacklist). Client thread.
     */
    public static boolean isEtherwarpable(BlockPos pos) {
        Level level = Minecraft.getInstance().level;
        if (level == null) {
            return false;
        }
        LevelEtherGrid grid = new LevelEtherGrid(level);
        return new EtherSearch(grid).etherwarpable(pos.getX(), pos.getY(), pos.getZ())
                && (grid.flags(pos.getX(), pos.getY(), pos.getZ()) & EtherSearch.BLACKLIST) == 0;
    }

    /**
     * An Auto Routes path pair: the fewest warps there are onto exactly {@code to}, proved by {@link ExactWarpSearch}
     * within {@code exactNanos} (the floor graph's plan is its upper bound and its fallback). {@code to} itself may be
     * any etherwarpable block - he placed the node there - but no landing on the way is ever a bottom slab or any
     * other blacklisted block. {@link #lastExact} says what was proved.
     */
    public static List<Node> findOptimalPath(Vec3 from, BlockPos to, PathConfig cfg, double dist, DungeonLayout layout,
                                             long exactNanos) {
        return findOptimalPath(from, to, cfg, dist, layout, exactNanos, null);
    }

    /**
     * {@link #findOptimalPath} with {@code air}: blocks (packed with {@link EtherSearch#pack}) planned as if they were
     * not there - Breaker Aura's picks, which it breaks as he goes by (RoutePathPlanner). Rays pass them and a landing
     * under one has its head room. The shared floor graph never sees them: its plan is only kept if it still lands
     * hop by hop in that world. When the exact search runs out of {@code exactNanos} without proving its answer,
     * {@link #lastProver} is left with the rest of the proof (no deadline) for the caller to run off this thread.
     */
    public static List<Node> findOptimalPath(Vec3 from, BlockPos to, PathConfig cfg, double dist, DungeonLayout layout,
                                             long exactNanos, java.util.Set<Long> air) {
        return planFloor(from, to, -1, cfg, dist, layout, true, exactNanos, true, air);
    }

    /** The rest of an unfinished proof: run it on any thread; {@link #cancel} stops it from any other. */
    public interface Prover {
        /** The fewest-warp route if it has fewer warps than the plan already returned, else null. Blocks. */
        default List<Node> run() {
            return run(Long.MAX_VALUE);
        }

        /** {@link #run()} stopped at {@code deadlineNanos} (then not {@link #proven}). */
        List<Node> run(long deadlineNanos);

        /** After {@link #run}: whether the answer is proved (false only when canceled). */
        boolean proven();

        /** After {@link #run}: no route has fewer warps than this. */
        int fewerThan();

        void cancel();
    }

    /** Set by {@link #findOptimalPath} when its answer is not proved yet; null when it is. */
    public static volatile Prover lastProver;

    /**
     * How long a map click searches for fewer warps before its first warp: none (killer560, 2026-10-11: "The
     * interactive map must START moving near-instantly on a click"). It flies the floor graph's plan at once and
     * {@link #remainderProver} shortens what is left of it while he flies (ClearExecutor).
     */
    public static final long MAP_EXACT_NANOS = 0L;
    /**
     * A map click whose graph plan has more warps than this is flown unproved without trying: on tools/bench/exact.sh
     * (-Dfar) proving a whole-floor route takes 1-23 s on six threads (median 1.9 s), and a 4-warp one 20-150 ms, so
     * the map would only add a quarter second to every long click for nothing. Path nodes have no such cap.
     */
    public static final int MAP_EXACT_MAX_GRAPH_WARPS = 5;
    /**
     * How long a path node's plan searches on the planner thread before it hands the rest of the proof to
     * {@link #lastProver} (killer560, 2026-10-11: path nodes must ALWAYS be proved - there is no give-up, only a
     * hand-over so the Interactive Map's planner thread is not held).
     */
    public static final long PATH_EXACT_NANOS = 1_500_000_000L;
    /**
     * A saved path hop held mid-flight and planned again from where he stands (RouteExecutor.replanHops): the floor
     * graph's plan flies at once, unproved; the exact search gets {@link #PATH_EXACT_NANOS} only when the graph has no
     * plan. His 2026-11-22 Slime #7 stood 17 ticks while the proof (842 ms) showed the graph's 5 warps, found in 1.6 ms,
     * were already the fewest (arholds-1123). Negative = this rule.
     */
    public static final long HOLD_EXACT_NANOS = -PATH_EXACT_NANOS;
    /** The exact search never looks for routes longer than this when the graph has no plan to bound it. */
    private static final int EXACT_MAX_WARPS = 16;

    /**
     * What the last plan's exact search proved, for the caller's chat line: the graph's warps (-1: none, or it only
     * landed near), the returned warps, whether they are proved the fewest, and how many warps were proved impossible.
     */
    public record ExactInfo(int graphWarps, int warps, boolean proven, int fewerThan, double graphMs, double ms,
                            String why) {
    }

    /** Written by the planner thread at the end of every plan; read by the caller once the plan is handed back. */
    public static volatile ExactInfo lastExact;

    /**
     * {@link #findDungeonPath}, and with {@code exact} a "near" landing from the floor graph is not settled for
     * until the room-by-room planner has been asked for the block itself (see {@code ClearExecutor.etherPathExact}).
     */
    public static List<Node> findDungeonPath(Vec3 from, BlockPos to, PathConfig cfg, double dist,
                                             DungeonLayout layout, boolean exact) {
        return planFloor(from, to, -1, cfg, dist, layout, exact, MAP_EXACT_NANOS, false);
    }

    /**
     * Fewest warps into one map tile: any landing in the clicked tile at its floor height, as
     * {@link TeleportUtils#etherwarpableInTile} defines it - killer560 (2026-10-01): "it just needs to go to that
     * room [...] It can choose anywhere in that room whatever is fastest." {@code to} is the block
     * etherwarpableInTile picked, used if no landing of the tile can be reached.
     *
     * @param tileIdx the 11x11 map index of the clicked tile (as {@link DungeonLayout#cellCenter(int)} takes it)
     */
    public static List<Node> findDungeonPathToTile(Vec3 from, BlockPos to, int tileIdx, PathConfig cfg, double dist,
                                                   DungeonLayout layout) {
        return planFloor(from, to, tileIdx, cfg, dist, layout, false, MAP_EXACT_NANOS, false);
    }

    /**
     * A map trip planned with {@code air} (packed blocks) read as not there: the green room's gate before the run starts,
     * which opens at the start (ClearExecutor's pre-run hold). {@code tileIdx} -1 for one block, as
     * {@link #findDungeonPath(Vec3, BlockPos, PathConfig, double, DungeonLayout, boolean)}. The floor graph reads the real
     * world (the gate shut), so the exact search gets {@code exactNanos} to find the way through it.
     */
    public static List<Node> findDungeonPathThrough(Vec3 from, BlockPos to, int tileIdx, PathConfig cfg, double dist,
                                                    DungeonLayout layout, boolean exact, java.util.Set<Long> air,
                                                    long exactNanos) {
        // Room by room first, in the world with the gate gone: the floor graph is shared and keeps the gate shut, and the
        // exact search over the whole floor took its 1.5 s and found nothing on a 5-warp trip (testkit 1101-prerun-trip,
        // first run), where the room-by-room legs found it in 10 ms.
        List<Node> legacy = legacyDungeonPath(from, to, cfg, dist, layout, air);
        return legacy != null ? legacy : planFloor(from, to, tileIdx, cfg, dist, layout, exact, exactNanos, false, air);
    }

    /**
     * Test hook (docs/TESTING-HOOKS.md): every tile click also plans itself without the center preference and logs
     * that plan's warps and landing, so the testkit can check the preference never costs a warp.
     */
    private static final String CHECK_FEWEST = "killer560.test.checkFewest";

    /** No path is longer than this. */
    private static final int MAX_WARPS = 48;
    /**
     * Bucket width: one node per 2x2 columns and height (doorways and tile center lines: every landing). 2026-10-05:
     * 3 -> 2 with PARTIAL_FROM 0.6 -> 0.3 took tools/bench/FloorBench whole floors from 8.26 to 8.04 warps a click
     * (the every-landing reference: 7.81 on the same 180 clicks, where bucket 3 took 8.19 and bucket 2 takes 8.01),
     * for 1.9x the edges and warm-up rays - affordable once EtherSearch.aimPast cut a warm-up's rays by 44-71%.
     * Bucket 1 reaches the reference (7.89 vs 7.88) but clicks take 11-14 ms at p95 and the graph holds 12M edges.
     */
    private static final int BUCKET = 2;
    /** A line blocked past this fraction of the way to a landing gets the full 18-point aim (WarpGraph). */
    private static final double PARTIAL_FROM = 0.3;

    private static List<Node> planFloor(Vec3 from, BlockPos to, int tileIdx, PathConfig cfg, double dist,
                                        DungeonLayout layout, boolean exactWanted, long exactNanos, boolean onBlock) {
        return planFloor(from, to, tileIdx, cfg, dist, layout, exactWanted, exactNanos, onBlock, null);
    }

    private static List<Node> planFloor(Vec3 from, BlockPos to, int tileIdx, PathConfig cfg, double dist,
                                        DungeonLayout layout, boolean exactWanted, long exactNanos, boolean onBlock,
                                        java.util.Set<Long> air) {
        List<Node> plan = planFloorAny(from, to, tileIdx, cfg, dist, layout, exactWanted, exactNanos, onBlock, air);
        if (!onBlock || plan == null || plan.isEmpty()) {
            return plan;
        }
        // A path node's plan must end ON the node's block (killer560, 2026-10-12: "a path node must be 100% accurate").
        // When the block itself cannot be reached, the fallbacks below (the floor graph's near landing, the room-by-room
        // planner's "near") hand back a plan that ends on a block next to it, and the pair flew there and stopped short
        // of the node (testkit 634, Scaffolding: floor blocks under the walkway that no warp reaches, the plan landing on
        // a stair 4 up). Checked hop by hop in the world the plan was made for.
        Level level = Minecraft.getInstance().level;
        if (level == null) {
            return null;
        }
        EtherSearch es = new EtherSearch(AirOverride.wrap(new LevelEtherGrid(level), air));
        double[] look = new double[3];
        for (int i = 0; i < plan.size(); i++) {
            Node n = plan.get(i);
            BlockPos target = i + 1 < plan.size() ? plan.get(i + 1).pos : to;
            double ey = n.y + EtherSearch.SNEAK_EYE;
            EtherSearch.look(n.yaw, n.pitch, look);
            int r = es.cast(n.x, ey, n.z, n.x + look[0] * dist, ey + look[1] * dist, n.z + look[2] * dist);
            boolean onIt = r == EtherSearch.LANDS && es.hitX == target.getX() && es.hitY == target.getY()
                    && es.hitZ == target.getZ();
            if (!onIt) {
                String ends = r == EtherSearch.MISS ? "nothing" : es.hitX + ", " + es.hitY + ", " + es.hitZ;
                LOGGER.info("[Path] path node {}: warp {} of {} lands on {}, not {} - the block itself cannot be"
                        + " reached by etherwarp; not planned", to.toShortString(), i + 1, plan.size(), ends,
                        target.toShortString());
                ExactInfo info = lastExact;
                lastExact = new ExactInfo(info == null ? -1 : info.graphWarps(), -1, info != null && info.proven(),
                        info == null ? 0 : info.fewerThan(), info == null ? 0 : info.graphMs(),
                        info == null ? 0 : info.ms(), "the block cannot be reached by etherwarp");
                unreachable = true;
                lastRefusal = "the block itself cannot be reached by etherwarp";
                return null;
            }
        }
        return plan;
    }

    /**
     * Set by {@link #findOptimalPath} when it refused a plan because it does not end on the block itself (the block
     * cannot be reached by etherwarp), so the caller can say so instead of "found no path".
     */
    public static volatile boolean unreachable;

    /** Why the last search on the planner thread found no plan, in a few words for chat (null = no reason known). */
    public static volatile String lastRefusal;

    /** {@link #lastRefusal} for a goal nothing warps back out of: the goal is the trouble, not where he stands. */
    public static final String NO_WAY_OUT = "no etherwarp leads back out of that block";
    /** {@link #lastRefusal} for a plan that could only end near the goal, on a block nothing warps out of. */
    public static final String NEAR_SEALED = "the nearest landing has no way out";

    /** Goals whose own route digs, booms or uses its way out of a pocket (a route's start node): not refused for having no way out. */
    private static final java.util.Set<BlockPos> OPENS_ITSELF = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static void markOpensItself(BlockPos goal) {
        if (OPENS_ITSELF.size() > 64) {
            OPENS_ITSELF.clear();
        }
        OPENS_ITSELF.add(goal.immutable());
    }

    private static List<Node> planFloorAny(Vec3 from, BlockPos to, int tileIdx, PathConfig cfg, double dist,
                                           DungeonLayout layout, boolean exactWanted, long exactNanos, boolean onBlock,
                                           java.util.Set<Long> air) {
        lastExact = null;
        unreachable = false;
        lastRefusal = null;
        lastProver = null;
        Level level = Minecraft.getInstance().level;
        if (level == null) {
            return null;
        }
        long t0 = System.nanoTime();
        LevelEtherGrid grid = new LevelEtherGrid(level);
        // What this plan's own searches read: the world with Breaker Aura's picks gone (path nodes only). The floor
        // graph always reads the real one (it is shared and keeps what its rays saw).
        EtherSearch.Grid view = AirOverride.wrap(grid, air);
        boolean airy = view != grid;
        if (tileIdx < 0 && !new EtherSearch(view).etherwarpable(to.getX(), to.getY(), to.getZ())) {
            LOGGER.info("[Path] {} is not etherwarpable - it is not solid, or there is no standing room over"
                    + " it. Nothing searched.", to);
            lastRefusal = "nothing to stand on at that block";
            return null;
        }
        if (tileIdx < 0 && !OPENS_ITSELF.contains(to) && !TeleportUtils.hasWayOut(to)) {
            // A trip there would be the last one (strand-cages-1126: a route's start node inside Cages' iron-bar cage).
            LOGGER.info("[Path] {} has no way out - no etherwarp from it lands anywhere else. Not going.", to);
            lastRefusal = NO_WAY_OUT;
            return null;
        }
        if (exactNanos < 0 && tileIdx < 0 && !airy) {
            // A held hop planned again (HOLD_EXACT_NANOS) in the room he stands in: the room's own exact search answers in
            // about a millisecond, where the floor graph's miss, the exact search and the fine room search ran 375 ms
            // (9 ticks) first and then came to the same answer (acstall-1201n, Diagonal: hop 3 held 13 ticks).
            int sr = layout.roomAtWorld(from.x, from.z);
            if (sr >= 0 && sr == layout.roomAtWorld(to.getX(), to.getZ())) {
                List<Node> quick = avoidRefused(from, null, a -> sameRoomPath(grid, new EtherSearch(grid), level, from, to,
                        cfg, dist, layout, sr, System.nanoTime(), 1));
                if (quick != null) {
                    return quick;
                }
            }
        }
        FloorGraphs graphs = graphFor(level, dist);
        EtherSearch.Hop start = startHop(from);
        WarpGraph.Goal goal = new WarpGraph.Goal();
        goal.x = to.getX();
        goal.y = to.getY();
        goal.z = to.getZ();
        goal.deadEnd = deadEnds(layout);
        goal.refusedFirst = TripCache.refusedLandings(from);
        int tile6 = tileIdx < 0 ? -1 : ((tileIdx / DungeonLayout.GRID) / 2) * 6 + (tileIdx % DungeonLayout.GRID) / 2;
        String kind;
        WarpGraph.Goal exactFallback = null;
        if (tile6 >= 0) {
            FloorTiles tiles = graphTiles;
            int t = tile6;
            // Never a landing nothing warps back out of (TeleportUtils.hasWayOut, asked once a block for this plan).
            java.util.Map<Long, Boolean> wayOut = new java.util.concurrent.ConcurrentHashMap<>();
            goal.region = (x, y, z) -> tiles.tileOf(x, y, z) == t && wayOut.computeIfAbsent(EtherSearch.pack(x, y, z),
                    k -> TeleportUtils.hasWayOut(new BlockPos(x, y, z)));
            goal.tile = t;
            // Of the landings the fewest warps reach, the one nearest the middle of the clicked tile, not just past
            // its doorway - never a warp more for it.
            goal.preferX = tiles.x0 + 32 * (t % 6) + 0.5;
            goal.preferZ = tiles.z0 + 32 * (t / 6) + 0.5;
            kind = "tile";
            if (new EtherSearch(grid).etherwarpable(to.getX(), to.getY(), to.getZ())) {
                // No landing of the tile's floor band reachable: the block etherwarpableInTile picked, exactly.
                exactFallback = new WarpGraph.Goal();
                exactFallback.x = to.getX();
                exactFallback.y = to.getY();
                exactFallback.z = to.getZ();
                exactFallback.deadEnd = goal.deadEnd;
                exactFallback.refusedFirst = goal.refusedFirst;
            }
        } else {
            int room = layout.roomAtWorld(to.getX(), to.getZ());
            int tx = to.getX();
            int ty = to.getY();
            int tz = to.getZ();
            goal.near = (x, y, z) -> Math.abs(x - tx) <= NEAR_RADIUS && Math.abs(z - tz) <= NEAR_RADIUS
                    && Math.abs(y - ty) <= NEAR_RADIUS && layout.roomAtWorld(x, z) == room;
            kind = "exact";
        }
        // FloorGraphs.plan: the full graph once it is warm (finishing a re-warm after a block change first); before
        // that, the quick graph, which warms first and in about half a second.
        graphs.noColdTry = precomputing();
        List<EtherSearch.Hop> path;
        try {
            path = graphs.plan(grid, () -> new LevelEtherGrid(level), workers(), workerCount, start,
                    goal, exactFallback, t0, cfg.timeout() * 1_000_000L, MAX_WARPS);
        } finally {
            graphs.noColdTry = false;
        }
        if (graphs.usedExact) {
            kind = "tile, then its block";
        }
        WarpGraph graph = graphs.used;
        boolean warm = graph.warmDone() || graph.warmedOnce();
        if (precomputing()) {
            // TripCache: the graph's plan or nothing. No exact refinement (a press has none either: MAP_EXACT_NANOS), and
            // none of the fallbacks below - a goal the graph cannot plan is left for the press to plan for itself.
            lastPlanOnFull = graph == graphs.full && graph.warmDone();
            lastPlanNear = path != null && (graph.endedNear || graphs.usedExact);
            lastNoWay = path == null && graphs.provedNoWay;
            return airy || path == null ? null : toNodes(path);
        }
        if (airy && path != null && !path.isEmpty() && !landsOn(view, path, to, dist)) {
            // Planned in the world WITH the picked blocks: with them gone a hop can fly past its landing. Not a plan
            // here (the exact search below plans in the right world, unbounded).
            LOGGER.info("[Path] the floor graph's {} warp(s) do not land with Breaker Aura's {} pick(s) gone -"
                    + " searching without them", path.size(), air.size());
            path = null;
        }
        // The graph's plan is an upper bound, not the answer: prove it the fewest, or find the route with fewer warps.
        // killer560 (2026-10-09): "I will line up where it is only 1 etherwarp and it will take 2".
        // A path node wants the block itself: the graph's "already there" (within five blocks of it) is not.
        boolean onIt = BlockPos.containing(from.x, from.y - 0.5, from.z).equals(to);
        boolean graphOff = path != null && (graph.endedNear || graphs.usedExact || (onBlock && path.isEmpty() && !onIt));
        long budget = exactNanos >= 0 ? exactNanos : path != null && !graphOff ? 0 : -exactNanos;
        List<EtherSearch.Hop> fewer = exactRefine(level, view, () -> AirOverride.wrap(new LevelEtherGrid(level), air),
                start, to, tile6, goal.deadEnd, path, graphOff, budget,
                onBlock ? Integer.MAX_VALUE : MAP_EXACT_MAX_GRAPH_WARPS, onBlock, t0);
        if (fewer != null) {
            return toNodes(fewer);
        }
        if (path == null) {
            // The floor graph keeps one landing per 2x2 bucket, and its "no way" is a proof about THAT graph only: from
            // a nook on Atlas's ledge (testkit 404-sim-planner-gaps) every chain of real warps to the room's center passes
            // a landing no bucket kept, so the graph proved no way and nothing else was asked. Ask every landing of the
            // rooms he and the goal are in before giving up.
            List<EtherSearch.Hop> fine = finePlan(level, view, layout, from, to, start, goal, t0);
            if (fine != null) {
                return toNodes(fine);
            }
            List<EtherSearch.Hop> out = airy ? null : escapePlan(level, grid, layout, from, start, goal, exactFallback,
                    graphs, t0, cfg.timeout() * 1_000_000L);
            if (out != null) {
                return toNodes(out);
            }
        }
        long end = System.nanoTime();
        if (exactWanted && tile6 < 0 && path != null && graph.endedNear && !airy) {
            // The graph only lands NEAR the block (its 2x2 buckets can miss a ledge's own landings), or calls him
            // "already there" for standing within five blocks of it. The room-by-room planner aims at the block itself
            // first; take its plan when it has one, the graph's otherwise.
            List<Node> legacy = legacyDungeonPath(from, to, cfg, dist, layout);
            LOGGER.info("[Path] the floor graph only lands near {} - room by room: {}", to,
                    legacy == null ? "nothing, keeping the graph's plan" : legacy.size() + " warp(s)");
            if (legacy != null) {
                return legacy;
            }
            // Near is not there (banners-pocket-1202: "already there" from a closed pocket three blocks off his start node
            // ended the trip short, and every trip after it failed from that pocket): a near end nothing leaves is no plan.
            EtherSearch.Hop last = path.isEmpty() ? null : path.get(path.size() - 1);
            BlockPos nearBlock = last == null ? BlockPos.containing(from.x, from.y - 0.5, from.z)
                    : new BlockPos(last.bx, last.by, last.bz);
            if (!onIt && !nearBlock.equals(to) && !TeleportUtils.hasWayOut(nearBlock)) {
                LOGGER.info("[Path] the nearest end {} of the plan to {} has no way out - not taking it", nearBlock, to);
                lastRefusal = NEAR_SEALED;
                return null;
            }
        }
        if (path != null && path.isEmpty()) {
            LOGGER.info("[Path] already there ({}), {} ms", kind, ms(end - t0));
            return new ArrayList<>();
        }
        // Not for an exact request: the graph's 2x2 buckets miss ledge landings, and "no way" from a ledge chest down
        // to the spot Auto Blaze shot from was wrong - the room-by-room planner had just walked him up it.
        if (path == null && graphs.provedNoWay && !exactWanted) {
            // The warm graph proves nothing reaches it from here (a closed door, a sealed room) - on ITS landings and
            // aims; the fine room search above has already asked every landing of his and the goal's rooms. The
            // room-by-room planner would only spend its 670 ms failing too.
            LOGGER.info("[Path] no way to {} {} from here on the floor graph ({} ms) - not trying room by room", kind,
                    to, ms(end - t0));
            lastRefusal = "no chain of warps from where you stand reaches it";
            return null;
        }
        if (path == null) {
            LOGGER.info("[Path] fewest-warps graph found nothing for {} {} in {} ms ({}; {} graph; {} node(s) worked"
                            + " out now, graph {} node(s), warm-up {}) - room by room instead", kind, to, ms(end - t0),
                    graphs.timedOut ? "out of time" : "no way", graphs.usedName, graph.expandedCold, graph.nodeCount(),
                    graph.warmDone() ? "done" : "still running");
            LOGGER.info("[Path] not a proof of no way because: {}", graph.noWayWhy);
            if (airy) {
                // The room-by-room planner reads the world with the picks in it; the exact search above already
                // searched the one without them.
                return null;
            }
            return legacyDungeonPath(from, to, cfg, dist, layout);
        }
        String landing = graph.firmFixed > 0 || graph.firmDropped > 0 || graph.fragileLeft
                ? "; " + graph.firmFixed + " aim(s) moved to one that holds, " + graph.firmDropped
                + " fragile hop(s) dropped (searches " + graph.firmMs + " ms)" + (graph.fragileLeft ? ", ONE STILL FRAGILE" : "") : "";
        if (tile6 >= 0 && !graphs.usedExact && graph.lastDepth >= 0) {
            landing += "; landing " + graph.lastDepth + " block(s) from the tile center";
            if (Boolean.getBoolean(CHECK_FEWEST)) {
                // The testkit's check that the center preference never costs a warp: the same click on the same
                // graph with the preference off, which lands where the search first reaches the tile.
                WarpGraph.Goal plain = new WarpGraph.Goal();
                plain.x = goal.x;
                plain.y = goal.y;
                plain.z = goal.z;
                plain.region = goal.region;
                plain.tile = goal.tile;
                plain.deadEnd = goal.deadEnd;
                List<EtherSearch.Hop> p2 = graph.plan(grid, start, plain, System.nanoTime() + 200_000_000L, MAX_WARPS);
                landing += p2 == null ? "; [check] without the center preference: nothing"
                        : String.format(java.util.Locale.ROOT, "; [check] without the center preference: %d warp(s),"
                        + " landing %d block(s) from the tile center", p2.size(), (int) Math.floor(Math.max(
                        Math.abs(graph.lastLandX + 0.5 - goal.preferX), Math.abs(graph.lastLandZ + 0.5 - goal.preferZ))));
            }
        }
        // One line a click, so the cost can be read off his log rather than guessed at.
        LOGGER.info("[Path] {} warp(s) ({}{}), total {} ms on the {} graph: start {} ms, aim set {} ms ({} node(s)),"
                        + " backward labels {} ms ({} node(s)); {} node(s) worked out now, {} known, {} edge(s), {}"
                        + " ray(s); exact heuristic {}; graph {} node(s), warm-up {}; {} section(s) filled{}; before the"
                        + " search: block changes {} ms, quick graph {} ms, re-warm {} ms",
                path.size(), kind, graph.endedNear ? ", near: the block itself cannot be reached" : "",
                ms(end - t0), graphs.usedName, ms(graph.nanosStart), ms(graph.nanosAimSet), graph.goalSetSize,
                ms(graph.nanosLabels), graph.labelled, graph.expandedCold, graph.expandedWarm, graph.edgesScanned,
                graph.rays, graph.usedFields ? "yes" : "no", graph.nodeCount(), warm ? "done" : "still running",
                grid.filled, landing, ms(graphs.nanosChanges), ms(graphs.nanosQuickFinish), ms(graphs.nanosFullFinish));
        return toNodes(path);
    }

    /**
     * Planner thread. The fewest warps there are, by {@link ExactWarpSearch}, bounded by the graph's plan: null when
     * the graph's plan already has the fewest (proved), when nothing shorter is found in time (logged as NOT proved),
     * or when nothing reaches the goal at all; otherwise the shorter route. Sets {@link #lastExact}.
     *
     * @param graphPath the floor graph's plan, or null
     * @param graphOff  the graph's plan does not end on the goal itself (a near landing, a tile's fallback block)
     */
    private static List<EtherSearch.Hop> exactRefine(Level level, EtherSearch.Grid grid,
                                                     java.util.function.Supplier<EtherSearch.Grid> grids,
                                                     EtherSearch.Hop start, BlockPos to, int tile6,
                                                     EtherSearch.CellTest deadEnd, List<EtherSearch.Hop> graphPath,
                                                     boolean graphOff, long budget, int maxGraphWarps,
                                                     boolean handOver, long t0) {
        int graphWarps = graphPath == null || graphOff ? -1 : graphPath.size();
        double graphMs = (System.nanoTime() - t0) / 1e6;
        if (graphOff && graphPath != null && graphPath.isEmpty()) {
            graphPath = null;   // "already there" near the block, not on it: search it from scratch
        }
        if (graphWarps > maxGraphWarps) {
            lastExact = new ExactInfo(graphWarps, graphWarps, false, 1, graphMs, 0, "long map route, not tried");
            LOGGER.info("[Path] exact: not tried - a {}-warp map route takes seconds to prove; flying the graph's plan,"
                    + " NOT proved the fewest", graphWarps);
            return null;
        }
        if (graphPath != null && graphPath.isEmpty()) {
            lastExact = new ExactInfo(0, 0, true, 0, graphMs, 0, "already there");
            return null;
        }
        if (graphWarps == 1) {
            lastExact = new ExactInfo(1, 1, true, 1, graphMs, 0, "one warp");
            LOGGER.info("[Path] exact: 1 warp - the fewest there can be (graph {} ms)", ms(System.nanoTime() - t0));
            return null;
        }
        WarpGraph.LandingRule rule = graphRule;
        if (rule == null || budget <= 0) {
            lastExact = new ExactInfo(graphWarps, graphWarps, false, 1, graphMs, 0, "no exact search");
            return null;
        }
        ExactWarpSearch ex = exactSearch(grid, grids, deadEnd);
        ExactWarpSearch.Goal eg = exactGoal(to, tile6);
        int max = graphWarps > 0 ? graphWarps - 1 : EXACT_MAX_WARPS;
        List<EtherSearch.Hop> route = ex.plan(start, eg, max, System.nanoTime() + budget);
        double ms = ex.nanos / 1e6;
        String stats = String.format(java.util.Locale.ROOT, "exact search %.1f ms after the graph's %.1f ms, %d landing(s)"
                        + " read, %d forward and %d backward layer(s), %d aim point(s), %d ray(s), %d thread(s)", ms, graphMs,
                ex.landings, ex.forwardLayers, ex.backwardLayers, ex.aimTests, ex.rays, Math.max(1, workerCount));
        if (route != null) {
            lastExact = new ExactInfo(graphWarps, route.size(), true, route.size(), graphMs, ms, "fewer than the graph");
            LOGGER.info("[Path] exact: {} warp(s) - the fewest there are (proved) - where the floor graph had {}; {}{},"
                            + " total {} ms", route.size(), graphWarps < 0 ? "none" : graphWarps, stats,
                    ex.tieBreakCut ? " (out of time choosing among them)" : "", ms(System.nanoTime() - t0));
            return route;
        }
        if (ex.timedOut) {
            lastExact = new ExactInfo(graphWarps, graphWarps, false, ex.fewerThan, graphMs, ms, "out of time");
            if (handOver) {
                // Not a give-up: the proof goes on, without a deadline, wherever the caller runs it.
                lastProver = prover(grid, grids, deadEnd, start, eg, max);
                LOGGER.info("[Path] exact: not proved in its {} ms on the planner thread - the proof carries on in the"
                        + " background (no route of fewer than {} warp(s) so far); {}", budget / 1_000_000L,
                        ex.fewerThan, stats);
                return null;
            }
            LOGGER.info("[Path] exact: out of its {} ms - {} NOT proved the fewest (no route of fewer than {} warp(s)"
                            + " exists); {}", budget / 1_000_000L,
                    graphWarps < 0 ? "nothing found yet," : "the graph's " + graphWarps + " warp(s), the best found, is",
                    ex.fewerThan, stats);
            return null;
        }
        if (graphWarps > 0) {
            lastExact = new ExactInfo(graphWarps, graphWarps, true, graphWarps, graphMs, ms, "graph proved");
            LOGGER.info("[Path] exact: the graph's {} warp(s) is the fewest there are (proved); {}", graphWarps, stats);
        } else {
            lastExact = new ExactInfo(graphWarps, -1, true, ex.fewerThan, graphMs, ms, "no route");
            LOGGER.info("[Path] exact: no route onto {} within {} warp(s) (proved); {}",
                    eg.region != null ? "the tile" : to.toShortString(), max, stats);
        }
        return null;
    }

    /** An exact search over the floor graph's landing rule and bounds, reading {@code grid}. */
    private static ExactWarpSearch exactSearch(EtherSearch.Grid grid, java.util.function.Supplier<EtherSearch.Grid> grids,
                                               EtherSearch.CellTest deadEnd) {
        return new ExactWarpSearch(grid, grids, workers(), workerCount, graphRange, STAND_OFFSET, EtherSearch.SNEAK_EYE,
                graphRule::ok, deadEnd, graphMinX, graphMaxX, graphMinZ, graphMaxZ, graphMinY, graphMaxY);
    }

    /** The exact search's goal: the block, or (tile6 >= 0) the tile's click region, nearest its center first. */
    private static ExactWarpSearch.Goal exactGoal(BlockPos to, int tile6) {
        FloorTiles tiles = graphTiles;
        ExactWarpSearch.Goal eg = new ExactWarpSearch.Goal();
        eg.x = to.getX();
        eg.y = to.getY();
        eg.z = to.getZ();
        if (tile6 >= 0 && tiles != null) {
            int t = tile6;
            int cx = tiles.x0 + 32 * (t % 6);
            int cz = tiles.z0 + 32 * (t / 6);
            eg.region = (x, y, z) -> tiles.tileOf(x, y, z) == t;
            eg.rx0 = cx - 14;
            eg.rx1 = cx + 14;
            eg.rz0 = cz - 14;
            eg.rz1 = cz + 14;
            eg.preferX = cx + 0.5;
            eg.preferZ = cz + 0.5;
        }
        return eg;
    }

    /**
     * A proof with no deadline: the fewest warps from {@code start} to the goal with at most {@code max}. Its own grid
     * on whatever thread runs it (never the floor graph), the workers for its rays.
     */
    private static Prover prover(EtherSearch.Grid ownerGridIgnored, java.util.function.Supplier<EtherSearch.Grid> grids,
                                 EtherSearch.CellTest deadEnd, EtherSearch.Hop start, ExactWarpSearch.Goal eg, int max) {
        ExactWarpSearch[] holder = new ExactWarpSearch[1];
        boolean[] cancelled = {false};
        return new Prover() {
            private boolean proven;
            private int fewerThan;

            @Override
            public List<Node> run(long deadlineNanos) {
                ExactWarpSearch ex = exactSearch(grids.get(), grids, deadEnd);
                synchronized (holder) {
                    holder[0] = ex;
                    ex.cancelled = cancelled[0];
                }
                List<EtherSearch.Hop> route = ex.plan(start, eg, max, deadlineNanos);
                proven = !ex.timedOut;
                fewerThan = ex.fewerThan;
                LOGGER.info("[Path] exact (background): {} in {} ms - {} landing(s), {} aim point(s), {} ray(s)",
                        route != null ? route.size() + " warp(s), the fewest there are (proved)"
                                : proven ? "nothing with fewer than " + (max + 1) + " warp(s) - the plan is the fewest"
                                + " (proved)" : "stopped unproved", String.format(java.util.Locale.ROOT, "%.1f", ex.nanos / 1e6),
                        ex.landings, ex.aimTests, ex.rays);
                return route == null ? null : toNodes(route);
            }

            @Override
            public boolean proven() {
                return proven;
            }

            @Override
            public int fewerThan() {
                return fewerThan;
            }

            @Override
            public void cancel() {
                synchronized (holder) {
                    cancelled[0] = true;
                    if (holder[0] != null) {
                        holder[0].cancelled = true;
                    }
                }
            }
        };
    }

    /**
     * For the Interactive Map: the rest of a trip, from the stand {@code from} (where one of its warps starts) to its
     * goal, in fewer than {@code warpsLeft} warps if that can be done - null when the floor graph has never been made.
     * Any thread; reads its own grid.
     */
    public static Prover remainderProver(Vec3 from, BlockPos to, int tileIdx, int warpsLeft, DungeonLayout layout) {
        Level level = Minecraft.getInstance().level;
        if (level == null || graphRule == null || warpsLeft < 2) {
            return null;
        }
        int tile6 = tileIdx < 0 ? -1 : ((tileIdx / DungeonLayout.GRID) / 2) * 6 + (tileIdx % DungeonLayout.GRID) / 2;
        java.util.function.Supplier<EtherSearch.Grid> grids = () -> new LevelEtherGrid(level);
        return prover(null, grids, deadEnds(layout), startHop(from), exactGoal(to, tile6), warpsLeft - 1);
    }

    /** Whether every hop of {@code path} lands, in {@code grid}, where the next starts, and the last on {@code to}. */
    private static boolean landsOn(EtherSearch.Grid grid, List<EtherSearch.Hop> path, BlockPos to, double range) {
        EtherSearch es = new EtherSearch(grid);
        for (int i = 0; i < path.size(); i++) {
            EtherSearch.Hop h = path.get(i);
            int bx = i + 1 < path.size() ? path.get(i + 1).bx : to.getX();
            int by = i + 1 < path.size() ? path.get(i + 1).by : to.getY();
            int bz = i + 1 < path.size() ? path.get(i + 1).bz : to.getZ();
            if (!es.holds(h.x, h.y + EtherSearch.SNEAK_EYE, h.z, h.yaw, h.pitch, bx, by, bz, range)) {
                return false;
            }
        }
        return true;
    }

    /** The fine room search's budget: it runs only when the floor graph found nothing. */
    private static final long FINE_NANOS = 200_000_000L;
    /** The fine room search never plans more warps than this (it is for a nook in a room, not a floor). */
    private static final int FINE_MAX_WARPS = 8;

    /**
     * Planner thread. When the floor graph finds nothing: the same search over EVERY landing (bucket 1, every aim
     * point for a partly hidden line, his own position included) of only the room he stands in and the goal's room, in
     * a graph made for this one call - so it reads the world as it is now and holds nothing past it. Null when that
     * finds nothing either (a sealed pocket, a crack between two rooms' walls) or runs out of its budget.
     */
    private static List<EtherSearch.Hop> finePlan(Level level, EtherSearch.Grid grid, DungeonLayout layout, Vec3 from,
                                                  BlockPos to, EtherSearch.Hop start, WarpGraph.Goal goal, long t0) {
        WarpGraph.LandingRule base = graphRule;
        if (base == null || layout == null) {
            return null;
        }
        long f0 = System.nanoTime();
        int startRoom = layout.roomAtWorld(from.x, from.z);
        int goalRoom = layout.roomAtWorld(to.getX() + 0.5, to.getZ() + 0.5);
        if (startRoom < 0 || goalRoom < 0 || (startRoom != goalRoom && !openNeighbours(layout, startRoom, goalRoom))) {
            // Two rooms with no open door between them: every landing of the pair cannot join them, and the search
            // would only spend its whole budget saying so (testkit 95: a click into a room behind a locked door).
            return null;
        }
        WarpGraph.LandingRule rule = (g, x, y, z) -> {
            int r = layout.roomAtWorld(x + 0.5, z + 0.5);
            return (r == startRoom || r == goalRoom) && base.ok(g, x, y, z);
        };
        WarpGraph fine = new WarpGraph(graphRange, STAND_OFFSET, 1, rule, graphMinY, graphMaxY);
        fine.partialFrom = 0.0;
        fine.startPartialFrom = 0.0;
        fine.setExtraAimPoints(true);
        fine.setTiles(graphTiles);
        List<EtherSearch.Hop> path = fine.plan(grid, start, goal, f0 + FINE_NANOS, FINE_MAX_WARPS);
        long end = System.nanoTime();
        if (path == null || path.isEmpty()) {
            LOGGER.info("[Path] the fine room search found nothing either ({} ms, {} landing(s) worked out, {} ray(s){})",
                    ms(end - f0), fine.nodeCount(), fine.rays, fine.timedOut ? ", out of time" : "");
            return null;
        }
        LOGGER.info("[Path] the floor graph found no way to {}; the fine room search (rooms {} and {}) found {} warp(s){} in"
                        + " {} ms ({} landing(s) worked out, {} ray(s)), total {} ms{}", to, startRoom, goalRoom,
                path.size(), fine.endedNear ? " (near)" : "", ms(end - f0), fine.nodeCount(), fine.rays, ms(end - t0),
                fine.fragileLeft ? "; ONE STILL FRAGILE" : "");
        return path;
    }

    /**
     * Planner thread. When the warm floor graph finds nothing because every landing his first warp reaches joins nothing
     * else of it (a nook its 2x2 buckets cut off: his Pirate mast top at y 84, imap-nopath-1127, where every press out
     * of the room failed in 3-15 ms while a press inside it flew 6 warps): every landing of his room, as finePlan
     * searches them, onto the nearest landing the graph knows outside that nook, then the graph from there. Null when
     * the nook is not the reason (nothing of his room lies outside it), or either leg finds nothing.
     */
    private static List<EtherSearch.Hop> escapePlan(Level level, EtherSearch.Grid grid, DungeonLayout layout, Vec3 from,
                                                    EtherSearch.Hop start, WarpGraph.Goal goal,
                                                    WarpGraph.Goal exactFallback, FloorGraphs graphs, long t0,
                                                    long timeout) {
        WarpGraph graph = graphs.used;
        WarpGraph.LandingRule base = graphRule;
        int room = layout == null ? -1 : layout.roomAtWorld(from.x, from.z);
        if (base == null || room < 0 || graph != graphs.full || !graph.warmDone()) {
            return null;
        }
        long e0 = System.nanoTime();
        java.util.BitSet reach = graph.lastStartReach();
        EtherSearch.CellTest inRoom = (x, y, z) -> layout.roomAtWorld(x + 0.5, z + 0.5) == room
                && (goal.deadEnd == null || !goal.deadEnd.test(x, y, z));
        if (!graph.anyEdgedOutside(reach, inRoom)) {
            return null;
        }
        WarpGraph fine = new WarpGraph(graphRange, STAND_OFFSET, 1,
                (g, x, y, z) -> layout.roomAtWorld(x + 0.5, z + 0.5) == room && base.ok(g, x, y, z), graphMinY, graphMaxY);
        fine.partialFrom = 0.0;
        fine.startPartialFrom = 0.0;
        fine.setExtraAimPoints(true);
        fine.setTiles(graphTiles);
        WarpGraph.Goal out = new WarpGraph.Goal();
        out.x = goal.x;
        out.y = goal.y;
        out.z = goal.z;
        out.deadEnd = goal.deadEnd;
        out.refusedFirst = goal.refusedFirst;
        out.region = (x, y, z) -> {
            int u = graph.edgedNode(x, y, z);
            return u >= 0 && !reach.get(u) && inRoom.test(x, y, z);
        };
        // Twice the fine search's budget: about 90 landings off his mast top took 120-200 ms on a fully loaded test PC
        // (first press 202 ms, out of time at 200), where his own PC works out 760 in 113 ms.
        List<EtherSearch.Hop> first = fine.plan(grid, start, out, e0 + 2 * FINE_NANOS, FINE_MAX_WARPS);
        if (first == null || first.isEmpty() || fine.lastLandY == Integer.MIN_VALUE) {
            LOGGER.info("[Path] no way out of the {} node(s) the floor graph reaches from here: the room search found"
                    + " nothing ({} ms, {} landing(s) worked out{})", reach.cardinality(), ms(System.nanoTime() - e0),
                    fine.nodeCount(), fine.timedOut ? ", out of time" : "");
            return null;
        }
        long e1 = System.nanoTime();
        int lx = fine.lastLandX;
        int ly = fine.lastLandY;
        int lz = fine.lastLandZ;
        EtherSearch.Hop at = new EtherSearch.Hop(lx + 0.5, ly + STAND_OFFSET, lz + 0.5, lx, ly, lz, 0f, 0f);
        goal.refusedFirst = null;
        if (exactFallback != null) {
            exactFallback.refusedFirst = null;
        }
        List<EtherSearch.Hop> rest = graphs.plan(grid, () -> new LevelEtherGrid(level), workers(), workerCount, at, goal,
                exactFallback, e1, timeout, MAX_WARPS);
        LOGGER.info("[Path] the floor graph reaches only {} node(s) from here; the room search found {} warp(s) out onto"
                        + " {},{},{} in {} ms ({} landing(s) worked out), then the graph {} ({} ms), total {} ms",
                reach.cardinality(), first.size(), lx, ly, lz, ms(e1 - e0), fine.nodeCount(),
                rest == null ? "nothing" : rest.size() + " warp(s)", ms(System.nanoTime() - e1),
                ms(System.nanoTime() - t0));
        if (rest == null) {
            return null;
        }
        List<EtherSearch.Hop> trip = new ArrayList<>(first);
        trip.addAll(rest);
        return trip;
    }

    /** Whether a tile of room {@code a} and a tile of room {@code b} meet across a door cell that is not locked. */
    private static boolean openNeighbours(DungeonLayout layout, int a, int b) {
        int g = DungeonLayout.GRID;
        for (int t : layout.tiles(a)) {
            int tx = t % g;
            int tz = t / g;
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] d : dirs) {
                int dx = tx + d[0];
                int dz = tz + d[1];
                int fx = tx + 2 * d[0];
                int fz = tz + 2 * d[1];
                if (fx < 0 || fz < 0 || fx >= g || fz >= g) {
                    continue;
                }
                int door = dz * g + dx;
                if (layout.roomOfCell(fz * g + fx) == b && layout.isDoor(door) && !layout.isLocked(door)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Rooms an etherwarp cannot be used FROM: the rooms {@link AutoClearUtils#canPath} refuses to start in (the
     * rule: a maze, Boulder, a trap), which the sim enforces too (SimAbilities: traps, Teleport Maze, Boulder). A
     * path may land in one - the goal can be there - but never warp on from it.
     */
    private static EtherSearch.CellTest deadEnds(DungeonLayout layout) {
        boolean[] dead = new boolean[layout.roomCount()];
        boolean any = false;
        for (int r = 0; r < dead.length; r++) {
            String name = layout.name(r);
            var entry = layout.entry(r);
            boolean trap = entry != null && entry.type != null ? entry.type.equalsIgnoreCase("trap")
                    : name != null && name.contains("Trap");
            dead[r] = trap || (name != null && (name.contains("Maze") || name.contains("Boulder")));
            any |= dead[r];
        }
        if (!any) {
            return null;
        }
        // He stands in the middle of the block, and the server's room edge lies half a block past the map's (AutoTrap's
        // LEAVE_MARGIN note): a doorway block counted to the north room from its corner was the trap's to the server,
        // and the warp fired from it was refused (newtrap-1121, New Trap at rotation 180).
        return (x, y, z) -> {
            for (int i = 0; i < 5; i++) {
                double px = x + 0.5 + (i == 1 ? 0.5 : i == 2 ? -0.5 : 0);
                double pz = z + 0.5 + (i == 3 ? 0.5 : i == 4 ? -0.5 : 0);
                int r = layout.roomAtWorld(px, pz);
                if (r >= 0 && r < dead.length && dead[r]) {
                    return true;
                }
            }
            return false;
        };
    }

    // The graph lives as long as its floor: same level, same hop range, same sim state and altitude. Only the
    // planner thread ever touches it.
    private static volatile FloorGraphs graph;

    /** Whether this world's floor graph is warm ({@link #tickWarm} has given every landing its edges): a search is then
     *  milliseconds, where on a cold graph one can take a second. Any thread. */
    public static boolean graphWarm() {
        FloorGraphs g = graph;
        return g != null && graphLevel == Minecraft.getInstance().level && g.warmDone();
    }
    private static FloorTiles graphTiles;
    private static volatile Level graphLevel;
    private static volatile double graphRange;
    private static boolean graphSim;
    private static int graphYOffset;
    /** The floor graph's landing rule and floor height, for the fine room search (finePlan). Planner thread. */
    private static WarpGraph.LandingRule graphRule;
    private static int graphFloor;
    private static int graphMinY;
    private static int graphMaxY;
    /**
     * The graph's height band: from Hypixel's y 0 (the bottom of the dungeon world) to 71 over the floor (y 140), as the sim
     * shifts them. Rooms reach well under the floor - Altar's lower level stands 26 below it - and the old floor - 20
     * left every landing there out, so a path node on one was "no route (proved)" from anywhere above (killer560's
     * Altar #9 -> #10, 2026-10-12, testkit 941).
     */
    private static final int BAND_BELOW_FLOOR = 69;
    // Up to Hypixel's y 140, the top the live map scans rooms from (floor 69 + 71). At 45 the top of Higher Blaze, where
    // Auto Blaze takes the reward chest 47 over the floor, held no node, and a search from there started with no landing
    // in reach ("start 0 landing(s)"); at the end of fullclear-1016 run 004 every trip out failed and Auto Secret skipped
    // the floor's last three puzzles. With the band to 140 the same trip plans 7 warps (testkit 1016-sim-highblaze-out).
    private static final int BAND_ABOVE_FLOOR = 71;
    private static int graphMinX;
    private static int graphMaxX;
    private static int graphMinZ;
    private static int graphMaxZ;

    /** The 6x6 room tiles, each one's click region being etherwarpableInTile's first band. */
    private static final class FloorTiles implements WarpGraph.Tiles {
        final int x0;
        final int z0;
        final int floorY;

        FloorTiles(int x0, int z0, int floorY) {
            this.x0 = x0;
            this.z0 = z0;
            this.floorY = floorY;
        }

        @Override
        public int tileOf(int x, int y, int z) {
            int i = Math.floorDiv(x - x0 + 16, 32);
            int j = Math.floorDiv(z - z0 + 16, 32);
            if (i < 0 || j < 0 || i > 5 || j > 5) {
                return -1;
            }
            // TeleportUtils.etherwarpableInTile: 14 either side of the center, the center's y (70) +- 2.
            if (Math.abs(x - (x0 + 32 * i)) > 14 || Math.abs(z - (z0 + 32 * j)) > 14
                    || y < floorY + 1 - 2 || y > floorY + 1 + 2) {
                return -1;
            }
            return j * 6 + i;
        }

        @Override
        public int cellOf(int x, int z) {
            int i = Math.floorDiv(x - x0 + 16, 32);
            int j = Math.floorDiv(z - z0 + 16, 32);
            return i < 0 || j < 0 || i > 5 || j > 5 ? -1 : j * 6 + i;
        }

        @Override
        public int count() {
            return 36;
        }
    }

    /**
     * The one thread allowed to touch {@link #graph}: the Interactive Map's planner ({@code ClearExecutor}), which
     * hands it over on creation. WarpGraph is not thread-safe - two threads in {@code WarpGraph.node} at once can push
     * its node count past its arrays without growing them, and from then on every new node throws
     * ArrayIndexOutOfBounds one index higher and nothing plans for the rest of the floor (2026-10-06, 96-ar: Auto
     * Routes' path planner ran its search on its own thread while the warm-up ran on this one). Anything else that
     * wants a floor-graph plan submits it through {@code ClearExecutor.onPlanner}.
     */
    private static volatile Thread plannerThread;

    static void bindPlannerThread(Thread t) {
        plannerThread = t;
    }

    /** Planner thread. The floor's graphs, made fresh when the floor changes, with any block changes applied. */
    private static FloorGraphs graphFor(Level level, double range) {
        Thread owner = plannerThread;
        if (owner != null && Thread.currentThread() != owner) {
            throw new IllegalStateException("the floor graph is planner-thread only, called from "
                    + Thread.currentThread().getName());
        }
        boolean sim = com.killer560.hub.roomsim.SimState.isActive();
        int off = DungeonLayout.simYOffset();
        if (graph == null || graphLevel != level || graphRange != range || graphSim != sim || graphYOffset != off) {
            BlockPos first = DungeonLayout.cellCenter(0);
            BlockPos last = DungeonLayout.cellCenter(DungeonLayout.GRID * DungeonLayout.GRID - 1);
            int minX = first.getX() - 16;
            int minZ = first.getZ() - 16;
            int maxX = last.getX() + 16;
            int maxZ = last.getZ() + 16;
            int floor = 69 + off;
            int topY = level.getMaxY();
            WarpGraph.LandingRule rule = (g, x, y, z) -> x >= minX && x <= maxX && z >= minZ && z <= maxZ
                    && covered(g, x, y, z, floor, topY);
            graphRule = rule;
            graphFloor = floor;
            int minY = Math.max(level.getMinY(), floor - BAND_BELOW_FLOOR);
            int maxY = floor + BAND_ABOVE_FLOOR;
            graphMinY = minY;
            graphMaxY = maxY;
            graphMinX = minX;
            graphMaxX = maxX;
            graphMinZ = minZ;
            graphMaxZ = maxZ;
            WarpGraph made = new WarpGraph(range, STAND_OFFSET, BUCKET, rule, minY, maxY);
            FloorTiles tiles = new FloorTiles(first.getX(), first.getZ(), floor);
            made.setTiles(tiles);
            made.setFine(EtherwarpPathfinder::doorwayColumn);
            made.partialFrom = PARTIAL_FROM;
            // The quick graph a click uses until the full one is warm (FloorGraphs): same landing rule and tiles,
            // coarser, only the doorways' own center lines kept whole, cheap aims.
            WarpGraph quick = new WarpGraph(range, STAND_OFFSET, FloorGraphs.QUICK_BUCKET, rule, minY, maxY);
            quick.setTiles(tiles);
            quick.setFine(EtherwarpPathfinder::doorLineColumn);
            quick.partialFrom = FloorGraphs.QUICK_PARTIAL_FROM;
            // Where a door can stand (the 11 x 11 grid's cells between two rooms): the doorway's two ends, three blocks
            // either side of the seam. The ahead pass starts from their landings, so a closed door's far side is worked
            // out before it opens.
            int[] seeds = new int[2 * 2 * DungeonLayout.GRID * (DungeonLayout.GRID / 2 + 1)];
            int n = 0;
            for (int gz = 0; gz < DungeonLayout.GRID; gz++) {
                for (int gx = (gz + 1) % 2; gx < DungeonLayout.GRID; gx += 2) {
                    BlockPos c = DungeonLayout.cellCenter(gx, gz);
                    for (int d = -3; d <= 3; d += 6) {
                        seeds[n++] = c.getX() + (gx % 2 == 1 ? d : 0);
                        seeds[n++] = c.getZ() + (gx % 2 == 1 ? 0 : d);
                    }
                }
            }
            seeds = java.util.Arrays.copyOf(seeds, n);
            made.setAheadSeeds(seeds, floor - 3, floor + 3);
            quick.setAheadSeeds(seeds, floor - 3, floor + 3);
            graph = new FloorGraphs(made, quick);
            graphTiles = tiles;
            graphLevel = level;
            graphRange = range;
            graphSim = sim;
            graphYOffset = off;
            LevelEtherGrid.listener = made;   // which tells the quick graph too (WarpGraph.follower)
        }
        LevelEtherGrid.processChanges(level);
        return graph;
    }

    /**
     * Where the graph keeps every landing as its own node rather than one per 3x3: the doorway boxes between
     * neighboring tiles (3 wide along the seam, 7 deep across it - SimDoors' carve and the real doorways) and
     * the tile center lines every doorway's axis runs along. Every Catacombs door sits on a seam at a tile's center
     * line, so the long sights from one room into the next pass through a doorway along that line, and whether
     * one passes is decided by a block either way. On tools/bench/FloorBench (small floors, against every
     * landing with the full aim) this took the extra warps over the reference from 12% to under 5%.
     */
    private static boolean doorwayColumn(int x, int z) {
        BlockPos first = DungeonLayout.cellCenter(0);
        int wx = x - first.getX();
        int wz = z - first.getZ();
        int offX = Math.floorMod(wx + 16, 32) - 16;   // from the nearest tile center line
        int offZ = Math.floorMod(wz + 16, 32) - 16;
        int seamX = Math.floorMod(wx, 32) - 16;       // from the nearest seam
        int seamZ = Math.floorMod(wz, 32) - 16;
        return offX == 0 || offZ == 0 || (Math.abs(seamX) <= 3 && Math.abs(offZ) <= 1)
                || (Math.abs(seamZ) <= 3 && Math.abs(offX) <= 1);
    }

    /**
     * The quick graph's whole columns ({@link FloorGraphs}): only the line through the middle of each doorway, seven
     * columns deep across the seam, which every door's long sights pass along.
     */
    private static boolean doorLineColumn(int x, int z) {
        BlockPos first = DungeonLayout.cellCenter(0);
        int wx = x - first.getX();
        int wz = z - first.getZ();
        int offX = Math.floorMod(wx + 16, 32) - 16;
        int offZ = Math.floorMod(wz + 16, 32) - 16;
        int seamX = Math.floorMod(wx, 32) - 16;
        int seamZ = Math.floorMod(wz, 32) - 16;
        return (Math.abs(seamX) <= 3 && offZ == 0) || (Math.abs(seamZ) <= 3 && offX == 0);
    }

    /** {@link #coverTest} through any grid (warm-up workers read through their own). */
    private static boolean covered(EtherSearch.Grid grid, int x, int y, int z, int floor, int topY) {
        if (y <= floor + COVER_FLOOR_SLACK) {
            return true;
        }
        int top = Math.min(topY, y + COVER_SCAN);
        for (int yy = y + 3; yy <= top; yy++) {
            if ((grid.flags(x, yy, z) & EtherSearch.AIR) == 0) {
                return true;
            }
        }
        return false;
    }

    private static volatile boolean warmInFlight;
    private static java.util.concurrent.ExecutorService workers;
    private static int workerCount;

    /** Worker threads for warming: a quarter of the cores, one to six. One means the planner thread alone. */
    private static java.util.concurrent.ExecutorService workers() {
        if (workers == null) {
            workerCount = Math.max(1, Math.min(6, Runtime.getRuntime().availableProcessors() / 4));
            if (workerCount > 1) {
                workers = java.util.concurrent.Executors.newFixedThreadPool(workerCount, r -> {
                    Thread t = new Thread(r, "killer560smod-etherwarm");
                    t.setDaemon(true);
                    t.setPriority(Thread.MIN_PRIORITY);
                    return t;
                });
            }
        }
        return workers;
    }

    /** One warm-up slice: a waiting click gets the planner thread after at most one of these (a batch and the field
     *  build stop at its end too, WarpGraph.warm). */
    private static final long WARM_SLICE_NANOS = 10_000_000L;
    /** A warm-up task gives the planner thread back after this long even with no click waiting. */
    private static final long WARM_TASK_NANOS = 250_000_000L;

    /**
     * Client thread, every tick: while he is in a dungeon with the Interactive Map on, keeps one warm-up slice
     * queued on the planner thread until every landing he can reach has its edges - so the click itself only has
     * to search. Stops on its own when the graph is warm; a block change that drops nodes starts it again.
     *
     * @param planner      the Interactive Map's planner thread
     * @param clickWaiting true while a click is waiting for or using the planner thread
     */
    public static void tickWarm(java.util.concurrent.ExecutorService planner,
                                java.util.function.BooleanSupplier clickWaiting, double range) {
        if (warmInFlight || clickWaiting.getAsBoolean() || !com.killer560.hub.util.JoinDefer.settled()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null || mc.player == null) {
            return;
        }
        FloorGraphs g = graph;
        if (g != null && graphLevel == level && graphRange == range && g.idle()
                && !LevelEtherGrid.hasPendingChanges()) {
            return;
        }
        Vec3 p = mc.player.position();
        warmInFlight = true;
        planner.submit(() -> {
            try {
                long g0 = System.nanoTime();
                FloorGraphs gr = graphFor(level, range);
                long t0 = System.nanoTime();
                long reval0 = gr.full.revalNanosTotal + gr.quick.revalNanosTotal;
                long nodes0 = gr.full.revalNodesTotal + gr.quick.revalNodesTotal;
                boolean wasDone = gr.full.warmDone();
                boolean quickWasDone = gr.quick.warmDone();
                int aheadWas = gr.quick.aheadNodes + gr.full.aheadNodes;
                boolean more = true;
                gr.aheadYield = () -> clickWaiting.getAsBoolean() || TripCache.jobWaiting();
                while (more && !clickWaiting.getAsBoolean() && !(gr.aheadHeld && gr.warmDone())
                        && System.nanoTime() - t0 < WARM_TASK_NANOS) {
                    more = gr.warm(new LevelEtherGrid(level), () -> new LevelEtherGrid(level), workers(),
                            workerCount, p.x, p.y, p.z, WARM_SLICE_NANOS, clickWaiting);
                }
                warmNanos += System.nanoTime() - t0;
                if (clickWaiting.getAsBoolean()) {
                    ClearExecutor.plannerRan("warm-up", g0, "reading changed sections " + ms(t0 - g0) + " ms, re-checking "
                            + (gr.full.revalNodesTotal + gr.quick.revalNodesTotal - nodes0) + " node(s) "
                            + ms(gr.full.revalNanosTotal + gr.quick.revalNanosTotal - reval0) + " ms");
                }
                if (!quickWasDone && gr.quick.warmDone() && !gr.full.warmDone()) {
                    LOGGER.info("[Path] quick floor graph warm: {} node(s), {} ms of planner time on {} thread(s)",
                            gr.quick.nodeCount(), ms(warmNanos), workerCount);
                }
                if (gr.quick.aheadNodes + gr.full.aheadNodes != aheadWas) {
                    LOGGER.info("[Path] floor graphs worked out ahead of the closed doors: quick {} node(s), full {} node(s)",
                            gr.quick.aheadNodes, gr.full.aheadNodes);
                }
                if (gr.full.warmDone() && !wasDone) {
                    LOGGER.info("[Path] floor graph warm: {} node(s), {} ms of planner time on {} thread(s), fields {} ms",
                            gr.full.nodeCount(), ms(warmNanos), workerCount, ms(gr.full.nanosFields));
                    warmNanos = 0;
                }
                warmFailureTraced = false;
            } catch (RuntimeException e) {
                // A retry follows every 50 ms, so the stack trace goes out once per run of failures, not 20 a second.
                if (!warmFailureTraced) {
                    warmFailureTraced = true;
                    LOGGER.warn("[Path] warm-up failed", e);
                } else {
                    LOGGER.warn("[Path] warm-up failed: {}", e.toString());
                }
            } finally {
                warmInFlight = false;
            }
        });
    }

    private static long warmNanos;
    /** Planner thread: the current run of warm-up failures has had its stack trace logged. */
    private static boolean warmFailureTraced;

    /**
     * The planner before the floor graph, kept as its fallback: the reference {@code findDungeonPath}, room-by-room legs
     * via {@link DungeonMapPathfinder}.
     *
     * <p><b>Every refusal says which one it is.</b> killer560 (2026-10-01): "interactive map fails anytime I
     * try to use it on sim", and all the feature printed was "Failed after 671ms" - which is the same message
     * for an unetherwarpable target, a room graph with no route, and a leg search that ran out of time. One
     * line per refusal settles it in a single run instead of a round of guesses.
     */
    private static List<Node> legacyDungeonPath(Vec3 from, BlockPos to, PathConfig cfg, double dist,
                                                DungeonLayout layout) {
        return legacyDungeonPath(from, to, cfg, dist, layout, null);
    }

    /**
     * {@link #legacyDungeonPath} reading {@code air} (packed blocks, or null) as not there. A plan whose first warp lands
     * where a warp from this spot never landed (TripCache's refused hops) is planned once more with that landing taken
     * out, and dropped if it still starts there (acwaits4-1122: the fallbacks picked the lost warp again).
     */
    private static List<Node> legacyDungeonPath(Vec3 from, BlockPos to, PathConfig cfg, double dist,
                                                DungeonLayout layout, java.util.Set<Long> air) {
        return avoidRefused(from, air, a -> legacyLegs(from, to, cfg, dist, layout, a));
    }

    /** {@code plan} with {@code air}; when its first warp lands on a refused landing, once more with those taken out. */
    static List<Node> avoidRefused(Vec3 from, java.util.Set<Long> air,
                                   java.util.function.Function<java.util.Set<Long>, List<Node>> plan) {
        List<Node> path = plan.apply(air);
        java.util.Set<Long> refused = TripCache.refusedLandings(from);
        if (path == null || !TripCache.refusesFirst(refused, path, null)) {
            return path;
        }
        java.util.Set<Long> without = new java.util.HashSet<>(refused);
        if (air != null) {
            without.addAll(air);
        }
        List<Node> again = plan.apply(without);
        boolean ok = again != null && !TripCache.refusesFirst(refused, again, null);
        LOGGER.info("[Path] room by room began with a warp that never landed from here - planned around it: {}",
                ok ? again.size() + " warp(s)" : "nothing");
        return ok ? again : null;
    }

    /** Room by room first is tried this long for a trip through a shut gate (acplay2-1201: his 12-01 Entrance to Atlas trip
     *  spent 670 ms failing it before the 1.2 s exact search that found the way; a success took 10 ms, testkit 1101-prerun-trip). */
    public static final long GATE_LEGACY_NANOS = 150_000_000L;

    /** The room-by-room planner's time budget: the config's, or {@link #GATE_LEGACY_NANOS} at most when a gate is read as air. */
    public static long legacyBudgetNanos(long timeoutNanos, boolean gate) {
        return gate ? Math.min(timeoutNanos, GATE_LEGACY_NANOS) : timeoutNanos;
    }

    private static List<Node> legacyLegs(Vec3 from, BlockPos to, PathConfig cfg, double dist,
                                         DungeonLayout layout, java.util.Set<Long> air) {
        Level level = Minecraft.getInstance().level;
        if (level == null) {
            return null;
        }
        long searchStart = System.nanoTime();
        LevelEtherGrid grid = new LevelEtherGrid(level);
        EtherSearch.Grid view = AirOverride.wrap(grid, air);
        EtherSearch search = new EtherSearch(view);
        if (!search.etherwarpable(to.getX(), to.getY(), to.getZ())) {
            LOGGER.info("[Path] {} is not etherwarpable - it is not solid, or there is no standing room over"
                    + " it. Nothing searched.", to);
            lastRefusal = "nothing to stand on at that block";
            return null;
        }
        int startRoom = layout.roomAtWorld(from.x, from.z);
        int goalRoom = layout.roomAtWorld(to.getX(), to.getZ());
        if (startRoom >= 0 && startRoom == goalRoom && view == grid) {
            List<Node> same = sameRoomPath(grid, search, level, from, to, cfg, dist, layout, startRoom,
                    searchStart, 2);
            if (same != null) {
                return same;
            }
        }
        if (startRoom < 0 || goalRoom < 0 || startRoom == goalRoom) {
            if (view != grid) {
                return null; // findPath reads the real world
            }
            List<Node> direct = findPath(from, to, cfg, dist, false, layout);
            if (direct == null) {
                LOGGER.info("[Path] No single-room path from {} to {} (startRoom {}, goalRoom {}) - the"
                        + " warp search found nothing within {} blocks a hop.", BlockPos.containing(from), to,
                        startRoom, goalRoom, dist);
                lastRefusal = "no chain of warps from where you stand reaches it";
            }
            return direct;
        }
        List<DungeonMapPathfinder.RoomStep> roomPath = DungeonMapPathfinder.findPath(layout, startRoom, goalRoom, false);
        if (roomPath == null) {
            // The usual cause is every door between here and there reading as LOCKED. DungeonLayout decides
            // that by testing whether the block at doorBlock(idx) is air, so a sim whose doorways are carved
            // at a different height than the one it checks locks the whole floor at once.
            int locked = lockedDoorCount(layout);
            long state = ((long) startRoom << 40) ^ ((long) goalRoom << 20) ^ locked;
            if (state != lastNoRoomRoute) {   // once per (rooms, locked doors): a retried trip logged it 7 times a second
                lastNoRoomRoute = state;
                LOGGER.info("[Path] No ROOM route from room {} to room {}: every door between them reads as"
                        + " locked or missing. {} door(s) on the grid are currently locked.", startRoom, goalRoom, locked);
            }
            lastRefusal = "every door on the way reads as locked";
            return null;
        }
        long deadline = searchStart + legacyBudgetNanos(cfg.timeout() * 1_000_000L, air != null && !air.isEmpty());
        EtherSearch.CellTest cover = coverTest(view, level);
        EtherSearch.CellTest dead = deadEnds(layout);
        List<EtherSearch.Hop> path = new ArrayList<>();
        EtherSearch.Hop cur = startHop(from);
        path.add(cur);
        int directLegs = 0;
        int searchedLegs = 0;
        int widenedLegs = 0;
        long expanded = 0;
        for (int i = 0; i < roomPath.size(); i++) {
            DungeonMapPathfinder.RoomStep step = roomPath.get(i);
            EtherSearch.Leg leg = leg(cfg, dist, deadline);
            int room = step.room();
            int nextRoom = -1;
            if (step.door() >= 0) {
                BlockPos door = DungeonLayout.doorBlock(step.door());
                // One below the door block, not a literal 68 - the sim shifts the whole floor.
                int gx = door.getX();
                int gy = door.getY() - 1;
                int gz = door.getZ();
                nextRoom = roomPath.get(i + 1).room();
                int next = nextRoom;
                leg.goalX = gx;
                leg.goalY = gy;
                leg.goalZ = gz;
                leg.directRadiusSq = 9;
                leg.isGoal = (x, y, z) -> {
                    int dx = x - gx;
                    int dy = y - gy;
                    int dz = z - gz;
                    return dx * dx + dy * dy + dz * dz <= 9
                            || (layout.roomAtWorld(x, z) == next && Math.abs(y - gy) <= 3);
                };
            } else {
                leg.goalX = to.getX();
                leg.goalY = to.getY();
                leg.goalZ = to.getZ();
                leg.directRadiusSq = 0;
                leg.isGoal = (x, y, z) -> x == to.getX() && y == to.getY() && z == to.getZ();
            }
            // BOUNDED TO THE ROOMS THIS LEG JOINS. A leg from one room into the next has no business landing in
            // a third, and without the bound a leg whose door is hard to see wanders the whole floor before it
            // gives up. If the bounded leg fails it is run once more unbounded, so the bound can only ever make
            // a search faster, never make one fail that used to work.
            int boundA = room;
            int boundB = nextRoom;
            // NO STOP IN A DEAD-END ROOM but the trip's own last landing (newtrap-1121): no ability works inside a
            // trap room, so a door leg that ended inside New Trap left the final warp to go from in there and Hypixel
            // refused it ("You cannot use abilities in this room!"). Only the floor graph honored this before.
            if (dead != null && step.door() >= 0) {
                EtherSearch.CellTest doorGoal = leg.isGoal;
                leg.isGoal = (x, y, z) -> !dead.test(x, y, z) && doorGoal.test(x, y, z);
            }
            EtherSearch.Leg thisLeg = leg;
            EtherSearch.CellTest alive = dead == null ? cover
                    : (x, y, z) -> cover.test(x, y, z) && (!dead.test(x, y, z) || thisLeg.isGoal.test(x, y, z));
            leg.landingOk = (x, y, z) -> {
                int r = layout.roomAtWorld(x, z);
                return (r == boundA || r == boundB) && alive.test(x, y, z);
            };
            List<EtherSearch.Hop> seg = search.searchLeg(cur, leg);
            expanded += search.expanded;
            if (seg == null && System.nanoTime() < deadline) {
                leg.landingOk = alive;
                seg = search.searchLeg(cur, leg);
                expanded += search.expanded;
                widenedLegs++;
            }
            if (seg == null && step.door() < 0 && System.nanoTime() < deadline) {
                // The last leg aims at one block. If that block cannot be reached at all (a chest in a sealed
                // alcove - see sameRoomPath), land as near it as the room allows rather than fail the click.
                int tx = to.getX();
                int ty = to.getY();
                int tz = to.getZ();
                int goalRoomFinal = room;
                leg.directRadiusSq = NEAR_RADIUS * NEAR_RADIUS;
                leg.isGoal = (x, y, z) -> Math.abs(x - tx) <= NEAR_RADIUS && Math.abs(z - tz) <= NEAR_RADIUS
                        && Math.abs(y - ty) <= NEAR_RADIUS && layout.roomAtWorld(x, z) == goalRoomFinal;
                seg = search.searchLeg(cur, leg);
                expanded += search.expanded;
                if (seg != null) {
                    LOGGER.info("[Path] {} itself cannot be reached; the last hop lands within {} block(s) of it",
                            to, NEAR_RADIUS);
                }
            }
            if (seg == null) {
                LOGGER.info("[Path] Room hop {} of {} failed: no warp chain from {} to {},{},{} (room {}, door {})."
                        + " The room route exists; this leg of it does not.", i + 1, roomPath.size(),
                        new BlockPos(cur.bx, cur.by, cur.bz), leg.goalX, leg.goalY, leg.goalZ, room, step.door());
                return null;
            }
            if (search.expanded == 0 && seg.size() > 1) {
                directLegs++;
            } else if (seg.size() > 1) {
                searchedLegs++;
            }
            for (int j = 1; j < seg.size(); j++) {
                path.add(seg.get(j));
            }
            cur = path.get(path.size() - 1);
        }
        if (path.size() < 2) {
            LOGGER.info("[Path] Room route from {} to {} is {} hop(s) long but produced no warps at all.",
                    startRoom, goalRoom, roomPath.size());
            return null;
        }
        long smoothStart = System.nanoTime();
        List<EtherSearch.Hop> smoothed = search.smooth(path, dist, false);
        long end = System.nanoTime();
        // One line a search, so the cost can be read off his log rather than guessed at.
        LOGGER.info("[Path] room by room: {} leg(s): {} direct, {} searched ({} widened, {} node(s) expanded, {} ray(s));"
                        + " {} section(s) filled; legs {} ms, smoothing {} ms, total {} ms, {} warp(s)",
                roomPath.size(), directLegs, searchedLegs, widenedLegs, expanded, search.rays, grid.filled,
                ms(smoothStart - searchStart), ms(end - smoothStart), ms(end - searchStart), smoothed.size());
        return toNodes(smoothed);
    }

    /** How close a same-room fallback landing must be to an unreachable target: blocks across, and up or down. */
    private static final int NEAR_RADIUS = 5;

    /**
     * A target in the room he is standing in: first exactly, kept inside the room; then, if the exact block
     * cannot be reached, the nearest landing within {@link #NEAR_RADIUS} of it, still inside the room.
     *
     * <p>killer560's log (2026-10-04): ten "No single-room path ... the warp search found nothing within 57.0
     * blocks a hop" lines at 670 ms each, for a target 14 blocks away. The target was Tic Tac Toe's chest, which
     * in that capture sits in a walled-off alcove: it is "etherwarpable" (solid, two air above) and no ray from
     * anywhere reaches it, so the unbounded search expanded the whole floor until the deadline - rebuilt from
     * the capture in {@code tools/bench} ({@code -Dttt=}), where the room alone is exhausted after 295 nodes.
     * Bounded to the room it fails in a few milliseconds, and the near search then puts him at the alcove wall.
     *
     * <p>Returns null when neither finds anything, and the caller then runs the old unbounded exact search, so a
     * target that could only be reached by leaving the room and coming back still works as it did.
     */
    private static List<Node> sameRoomPath(LevelEtherGrid grid, EtherSearch search, Level level, Vec3 from,
                                           BlockPos to, PathConfig cfg, double dist,
                                           DungeonLayout layout, int room, long searchStart, int passes) {
        long deadline = searchStart + cfg.timeout() * 1_000_000L;
        EtherSearch.CellTest cover = coverTest(grid, level);
        EtherSearch.CellTest inRoom = (x, y, z) -> layout.roomAtWorld(x, z) == room && cover.test(x, y, z);
        int tx = to.getX();
        int ty = to.getY();
        int tz = to.getZ();
        for (int pass = 0; pass < passes; pass++) {
            EtherSearch.Leg leg = leg(cfg, dist, deadline);
            leg.goalX = tx;
            leg.goalY = ty;
            leg.goalZ = tz;
            leg.landingOk = inRoom;
            if (pass == 0) {
                leg.directRadiusSq = 0;
                leg.isGoal = (x, y, z) -> x == tx && y == ty && z == tz;
            } else {
                leg.directRadiusSq = NEAR_RADIUS * NEAR_RADIUS;
                leg.isGoal = (x, y, z) -> Math.abs(x - tx) <= NEAR_RADIUS && Math.abs(z - tz) <= NEAR_RADIUS
                        && Math.abs(y - ty) <= NEAR_RADIUS && layout.roomAtWorld(x, z) == room;
            }
            List<EtherSearch.Hop> path = search.searchLeg(startHop(from), leg);
            if (path != null && path.size() >= 2) {
                List<EtherSearch.Hop> smoothed = search.smooth(path, dist, false);
                EtherSearch.Hop last = path.get(path.size() - 1);
                LOGGER.info("[Path] same room: {} in {} ms, {} warp(s){}", pass == 0 ? "exact" : "near",
                        ms(System.nanoTime() - searchStart), smoothed.size(),
                        pass == 0 ? "" : " - " + to + " itself cannot be reached, landing on " + last.bx + ","
                                + last.by + "," + last.bz);
                return toNodes(smoothed);
            }
            if (System.nanoTime() > deadline) {
                break;
            }
        }
        return null;
    }

    private static String ms(long nanos) {
        return String.format(java.util.Locale.ROOT, "%.2f", nanos / 1e6);
    }

    /** Feet height above the top of the block an etherwarp lands on. */
    public static final double STAND_OFFSET = 1.05;

    private static EtherSearch.Leg leg(PathConfig cfg, double dist, long deadline) {
        EtherSearch.Leg leg = new EtherSearch.Leg();
        leg.fan = EtherSearch.fan(dist, cfg.yawStep(), cfg.pitchStep());
        leg.hWeight = cfg.hWeight();
        // Block top + 1.05: the figure for where Hypixel's etherwarp lands the feet, and the dungeon sim's
        // server lands there too (SimAbilities.ETHERWARP_LANDING_OFFSET). The sim used to land at + 1.0 and
        // planned with that; one value now.
        leg.standOffset = STAND_OFFSET;
        leg.deadlineNanos = deadline;
        return leg;
    }

    private static EtherSearch.Hop startHop(Vec3 from) {
        BlockPos p = BlockPos.containing(from);
        return new EtherSearch.Hop(from.x, from.y, from.z, p.getX(), p.getY(), p.getZ(), 0f, 0f);
    }

    private static List<Node> toNodes(List<EtherSearch.Hop> hops) {
        List<Node> out = new ArrayList<>(hops.size());
        for (EtherSearch.Hop h : hops) {
            out.add(new Node(h.x, h.y, h.z, new BlockPos(h.bx, h.by, h.bz), h.yaw, h.pitch));
        }
        return out;
    }

    /** How far above a landing the sim's "is this under the dungeon's rock" test looks - see underCover. */
    private static final int COVER_SCAN = 64;
    private static final int COVER_FLOOR_SLACK = 6;

    /**
     * {@link TeleportUtils#underCover} read through the grid: a landing well above floor height must have something
     * other than air above it, or it is on the roof of the dungeon - in the sim and on Hypixel alike.
     */
    private static EtherSearch.CellTest coverTest(EtherSearch.Grid grid, Level level) {
        int floor = 69 + DungeonLayout.simYOffset();
        int maxY = level.getMaxY();
        return (x, y, z) -> {
            if (y <= floor + COVER_FLOOR_SLACK) {
                return true;
            }
            int top = Math.min(maxY, y + COVER_SCAN);
            for (int yy = y + 3; yy <= top; yy++) {
                if ((grid.flags(x, yy, z) & EtherSearch.AIR) == 0) {
                    return true;
                }
            }
            return false;
        };
    }

    /** How many of the grid's doors currently read as locked - the number that makes a "no room route"
     *  line mean something. */
    private static long lastNoRoomRoute = -1L;

    private static int lockedDoorCount(DungeonLayout layout) {
        int locked = 0;
        for (int idx = 0; idx < DungeonLayout.GRID * DungeonLayout.GRID; idx++) {
            if (layout.doorType(idx) != DungeonLayout.DOOR_NONE && layout.isLocked(idx)) {
                locked++;
            }
        }
        return locked;
    }
}
