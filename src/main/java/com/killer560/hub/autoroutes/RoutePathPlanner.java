package com.killer560.hub.autoroutes;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.autoclear.AirOverride;
import com.killer560.hub.livemap.autoclear.EtherSearch;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.livemap.autoclear.EtherwarpPathfinder;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Plans a PATH pair's etherwarps ONCE and saves them on the pair's first node, with the Interactive Map's own
 * planner and config. Hops are stored room-relative; {@link RouteExecutor} flies them with its etherwarp step.
 *
 * <p>A saved plan is valid while both nodes still stand where they did ({@link RouteNode#planFromX} and
 * {@link RouteNode#planToX}); otherwise it is stale and planned again.
 */
public final class RoutePathPlanner {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoroutes");
    /** Plans started since the game opened - read by the testkit to prove a replay did not plan again. */
    private static volatile int plansStarted;
    private static volatile boolean planning;

    private RoutePathPlanner() {
    }

    public static int plansStarted() {
        return plansStarted;
    }

    /** True when {@code src} is the first of a complete pair and its saved warps still describe that pair. */
    public static boolean valid(Route route, RouteNode src) {
        RouteNode dest = route == null ? null : route.pathDestination(src);
        return dest != null && !src.pathHops.isEmpty()
                && near(src.planFromX, src.x) && near(src.planFromY, src.y) && near(src.planFromZ, src.z)
                && near(src.planToX, dest.x) && near(src.planToY, dest.y) && near(src.planToZ, dest.z)
                && withinReach(src);
    }

    /**
     * Every saved warp is within THIS player's etherwarp range (a shared routes file may hold hops a friend's item
     * cannot reach); a longer hop makes the pair stale. Distances use the route's own frame.
     */
    static boolean withinReach(RouteNode src) {
        if (com.killer560.hub.livemap.autoclear.TeleportUtils.etherRange() <= 0) {
            // No etherwarp item in the hotbar: range unknown, so only a known shorter range makes a pair stale.
            return true;
        }
        double range = ClearExecutor.hopRange() + 0.5;
        double eyeHeight = TeleportUtils.eyeHeight(true);
        for (RouteNode.PathHop h : src.pathHops) {
            BlockPos t = h.target();
            if (t == null) {
                continue;
            }
            if (!reaches(h.ox(), h.oy() + eyeHeight, h.oz(), t, range)) {
                return false;
            }
        }
        return true;
    }

    /** Whether the nearest point of block {@code t} (what the warp's ray has to reach) is within {@code range} of the eye. */
    static boolean reaches(double ex, double ey, double ez, BlockPos t, double range) {
        double dx = Math.max(Math.max(t.getX() - ex, 0.0), ex - (t.getX() + 1.0));
        double dy = Math.max(Math.max(t.getY() - ey, 0.0), ey - (t.getY() + 1.0));
        double dz = Math.max(Math.max(t.getZ() - ez, 0.0), ez - (t.getZ() + 1.0));
        return dx * dx + dy * dy + dz * dz <= range * range;
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < 0.002;
    }

    /**
     * Plans every complete pair of {@code route} whose saved warps are stale, one after another, and says how many
     * warps each saved. Does nothing while a route runs (the executor plans what it fires) or a plan is under way.
     */
    public static void refreshStale(Route route, RouteCoords.Frame frame) {
        if (route == null || frame == null || planning || RouteExecutor.isRunning()) {
            LOGGER.info("[RoutePlan] stale-plan refresh skipped: route null={} frame null={} planning={} running={}",
                    route == null, frame == null, planning, RouteExecutor.isRunning());
            return;
        }
        String room = route.roomName();
        if (com.killer560.hub.autotrap.AutoTrap.isTrapRoom(room)) {
            // A trap room's path pairs are walked by AP3, never flown.
            LOGGER.info("[RoutePlan] stale-plan refresh skipped: {} is a trap room - its path pairs walk", room);
            return;
        }
        for (RouteNode n : route.nodes()) {
            if (n.type == RouteNode.Type.PATH && route.pathDestination(n) != null && !valid(route, n)
                    && !isProving(n)) {
                LOGGER.info("[RoutePlan] path #{} in {} is stale ({} saved warp(s)) - planning it", route.indexOf(n) + 1,
                        route.roomName(), n.pathHops.size());
                plan(route, frame, n, why -> {
                    if (why == null) {
                        refreshStale(route, RouteCoords.Frame.current());
                    }
                });
                return;
            }
        }
    }

    /**
     * Throws away EVERY saved path plan in every room's route, so each pair is planned again (this room's next via
     * {@link #refreshStale}, others when their route fires). Saves the routes file.
     *
     * @return {pairs cleared, rooms they were in}
     */
    public static int[] invalidateAll() {
        int pairs = 0;
        int rooms = 0;
        for (Route route : RouteStore.getInstance().routes().values()) {
            int before = pairs;
            boolean trap = com.killer560.hub.autotrap.AutoTrap.isTrapRoom(route.roomName());
            for (RouteNode n : route.nodes()) {
                // In a trap room the pair's plan is its saved AP3 walk.
                boolean had = !n.pathHops.isEmpty() || (trap && !n.walkSteps.isEmpty());
                if (n.type == RouteNode.Type.PATH && had) {
                    n.pathHops.clear();
                    if (trap) {
                        n.walkSteps.clear();
                    }
                    pairs++;
                }
            }
            rooms += pairs > before ? 1 : 0;
        }
        if (pairs > 0) {
            RouteStore.getInstance().save();
        }
        LOGGER.info("[AutoRoutes] replan: cleared {} saved path plan(s) in {} room(s)", pairs, rooms);
        return new int[]{pairs, rooms};
    }

    /** {@link #plan}'s answer for a pair whose two nodes share one block (no warps to save). */
    public static final String SAME_BLOCK = "the two path nodes are on the same block";

    /** Plans {@code src}'s pair now (async) and saves the warps; {@code done} runs on the client thread with null on
     *  success or the reason it failed. */
    public static void plan(Route route, RouteCoords.Frame frame, RouteNode src, Consumer<String> done) {
        Minecraft client = Minecraft.getInstance();
        RouteNode dest = route == null ? null : route.pathDestination(src);
        if (dest == null || frame == null || client.level == null) {
            LOGGER.info("[RoutePlan] plan refused: destination null={} frame null={} level null={}", dest == null,
                    frame == null, client.level == null);
            done.accept("no destination path node");
            return;
        }
        int a = route.indexOf(src) + 1;
        int b = route.indexOf(dest) + 1;
        if (com.killer560.hub.autotrap.AutoTrap.isTrapRoom(route.roomName())
                || com.killer560.hub.autotrap.AutoTrap.isTrapRoom(frame.roomName())) {
            // A trap room's pair walks (AP3's planner): no ability works there. Every caller lands here.
            LOGGER.info("[RoutePlan] path #{} -> #{} not planned with warps: {} is a trap room - the pair walks (AP3)", a,
                    b, route.roomName());
            done.accept("a trap room's path pair walks with AP3, it has no etherwarps to plan");
            return;
        }
        Vec3 from = RouteCoords.toReal(frame, src.relativePos());
        BlockPos below = blockUnder(frame, dest);
        BlockPos goal = goalFor(below);
        if (goal == null) {
            String why = "no etherwarpable block at or near path #" + b;
            LOGGER.info("[RoutePlan] path #{} -> #{} not planned: nothing etherwarpable at or near {}", a, b,
                    below.toShortString());
            AutoRoutesFeature.chatBad("Path #" + a + " -> #" + b + ": " + why + ".");
            done.accept(why);
            return;
        }
        DungeonLayout layout = DungeonLayout.capture();
        EtherwarpPathfinder.PathConfig cfg = ClearExecutor.pathConfig();
        double range = ClearExecutor.hopRange();
        // Source/destination as they stand NOW (a node may move while the search runs).
        double fx = src.x, fy = src.y, fz = src.z;
        double tx = dest.x, ty = dest.y, tz = dest.z;
        // Breaker node blocks are planned as gone (read here, on the client thread); one still standing makes the
        // warp land short, handled as any failed landing.
        java.util.Set<Long> air = breakerAir(route, frame, src);
        planning = true;
        plansStarted++;
        LOGGER.info("[AutoRoutes] Path #{} -> #{}: planning with the Interactive Map's floor planner, {} to {}{}", a, b,
                fmt(from), goal.toShortString(), air.isEmpty() ? "" : " (" + air.size()
                        + " breaker node block(s) planned as broken)");
        // On the Interactive Map's planner thread: the floor graph is shared with the map's warm-up, not thread-safe.
        ClearExecutor.onPlanner(() -> {
            long t0 = System.currentTimeMillis();
            List<EtherwarpPathfinder.Node> path = null;
            try {
                path = EtherwarpPathfinder.findOptimalPath(from, goal, cfg, range, layout,
                        EtherwarpPathfinder.PATH_EXACT_NANOS, air);
            } catch (Throwable e) {
                LOGGER.warn("[AutoRoutes] Path search failed: {}", e.toString());
            }
            long took = System.currentTimeMillis() - t0;
            List<EtherwarpPathfinder.Node> result = path;
            EtherwarpPathfinder.ExactInfo info = EtherwarpPathfinder.lastExact;
            EtherwarpPathfinder.Prover prover = EtherwarpPathfinder.lastProver;
            boolean unreachable = EtherwarpPathfinder.unreachable;
            client.execute(() -> {
                planning = false;
                String why = result == null && unreachable
                        ? "no etherwarp path ends on path #" + b + "'s block " + goal.toShortString()
                        + " - warps only land next to it; place the node on a block a warp can reach"
                        : save(route, frame, src, result, range, fx, fy, fz, tx, ty, tz, goal, !air.isEmpty());
                if (prover != null) {
                    // Unproved: what was found is saved and the proof carries on in its own thread; the pair waits for it.
                    prove(route, frame, src, prover, range, fx, fy, fz, tx, ty, tz, goal, !air.isEmpty(), a, b);
                    if (why != null && result == null) {
                        why = null;   // nothing yet, but the proof is still looking
                    }
                }
                if (prover != null) {
                    AutoRoutesFeature.chat(ModChat.text("Path "), ModChat.value("#" + a + " -> #" + b),
                            ModChat.text(": " + (src.pathHops.isEmpty() ? "nothing" : src.pathHops.size() + " warp(s)")
                                    + " so far"), ModChat.dim(" - proving it the fewest in the background..."));
                } else if (why == null) {
                    boolean proven = info != null && info.proven() && info.warps() == src.pathHops.size();
                    LOGGER.info("[AutoRoutes] Path #{} -> #{} planned by the floor planner: {} warp(s) in {} ms - saved, {}",
                            a, b, src.pathHops.size(), took, proven ? "the fewest there are (proved)"
                                    : "NOT proved the fewest" + (info == null ? "" : " (" + info.why()
                                    + ", none with fewer than " + info.fewerThan() + ")"));
                    AutoRoutesFeature.chat(ModChat.text("Path "), ModChat.value("#" + a + " -> #" + b),
                            ModChat.text(": " + src.pathHops.size() + " warp(s) saved"),
                            proven ? ModChat.dim(" (fewest possible, " + took + " ms)")
                                    : ModChat.bad(" (best found in " + took + " ms, not proved fewest)"));
                } else {
                    LOGGER.info("[AutoRoutes] Path #{} -> #{} not planned: {}", a, b, why);
                    if (!SAME_BLOCK.equals(why)) {
                        // A one-block pair is no failure.
                        AutoRoutesFeature.chatBad("Path #" + a + " -> #" + b + ": " + why + ".");
                    }
                }
                done.accept(why);
            });
        });
    }

    static BlockPos blockUnder(RouteCoords.Frame frame, RouteNode dest) {
        Vec3 d = RouteCoords.toReal(frame, dest.relativePos());
        return BlockPos.containing(d.x, d.y - 0.5, d.z);
    }

    /**
     * The block warps meant for {@code below} end on: it, else the nearest etherwarpable. A chunk the server has not sent reads
     * as air: the recorded block stands if the planner knows that room, else it would search nothing and he would stand there.
     */
    static BlockPos goalFor(BlockPos below) {
        Level level = Minecraft.getInstance().level;
        boolean lands = level != null && !level.isLoaded(below) ? TeleportUtils.etherwarpablePlanned(below) : TeleportUtils.etherwarpable(below);
        return lands ? below : TeleportUtils.nearestEtherwarpable(below);
    }

    /**
     * The rest of {@code src}'s warps planned again from {@code from} onto {@code goal}, for one flight only (a warp that
     * can no longer go is flown round). Nothing is saved. The graph's plan flies at once, unproved; the exact search runs only
     * without one ({@link EtherwarpPathfinder#HOLD_EXACT_NANOS}). {@code done} gets the hops, or null for no way.
     */
    public static void planFrom(Route route, RouteCoords.Frame frame, RouteNode src, BlockPos goal, Vec3 from,
                                boolean standingSolid, Consumer<List<RouteNode.PathHop>> done) {
        Minecraft client = Minecraft.getInstance();
        if (goal == null || client.level == null) {
            done.accept(null);
            return;
        }
        DungeonLayout layout = DungeonLayout.capture();
        EtherwarpPathfinder.PathConfig cfg = ClearExecutor.pathConfig();
        double range = ClearExecutor.hopRange();
        // standingSolid: a pick not yet broken is planned round, not through.
        java.util.Set<Long> air = standingSolid ? java.util.Set.of() : breakerAir(route, frame, src);
        ClearExecutor.onPlanner(() -> {
            List<EtherwarpPathfinder.Node> path = null;
            try {
                path = EtherwarpPathfinder.findOptimalPath(from, goal, cfg, range, layout,
                        EtherwarpPathfinder.HOLD_EXACT_NANOS, air);
            } catch (Throwable e) {
                LOGGER.warn("[AutoRoutes] Path search from here failed: {}", e.toString());
            }
            EtherwarpPathfinder.Prover prover = EtherwarpPathfinder.lastProver;
            if (prover != null) {
                prover.cancel();   // one flight: the found plan goes now, unproved
            }
            List<EtherwarpPathfinder.Node> result = path;
            client.execute(() -> {
                List<RouteNode.PathHop> hops = new ArrayList<>();
                done.accept(result == null || result.isEmpty()
                        || buildHops(frame, result, range, goal, !air.isEmpty(), hops) != null ? null : hops);
            });
        });
    }

    /**
     * {@link #planFrom} for a plan nobody waits for yet: the exact search alone, on a thread of its own, so that a trip never
     * queues behind it and it never queues behind a proof. At most {@code most} warps.
     */
    private static void planAside(RouteCoords.Frame frame, RouteNode dest, Vec3 from, int most, java.util.Set<Long> air,
                                  Consumer<List<RouteNode.PathHop>> done) {
        BlockPos goal = dest == null ? null : goalFor(blockUnder(frame, dest));
        EtherwarpPathfinder.Prover search = goal == null ? null
                : EtherwarpPathfinder.remainderProver(from, goal, -1, most + 1, DungeonLayout.capture(), air);
        if (search == null) {
            done.accept(null);
            return;
        }
        double range = ClearExecutor.hopRange();
        if (asideThread == null) {
            asideThread = worker("killer560smod-pathaside", Thread.NORM_PRIORITY); // a run may reach this path in a second
        }
        asideThread.submit(() -> {
            List<EtherwarpPathfinder.Node> path = null;
            try {
                path = search.run(System.nanoTime() + EtherwarpPathfinder.PATH_EXACT_NANOS);
            } catch (Throwable e) {
                LOGGER.warn("[AutoRoutes] Path search aside failed: {}", e.toString());
            }
            List<EtherwarpPathfinder.Node> result = path;
            Minecraft.getInstance().execute(() -> {
                List<RouteNode.PathHop> hops = new ArrayList<>();
                done.accept(result == null || result.isEmpty()
                        || buildHops(frame, result, range, goal, !air.isEmpty(), hops) != null ? null : hops);
            });
        });
    }

    /** More warps than the saved ones a repair may take. */
    private static final int REPAIR_EXTRA = 4;

    /** Pairs whose proof is still running (identity): RouteExecutor holds a pair until its proof is in. */
    private static final java.util.Set<RouteNode> PROVING =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private static final java.util.Map<RouteNode, EtherwarpPathfinder.Prover> PROVERS = new java.util.IdentityHashMap<>();
    private static java.util.concurrent.ExecutorService proofThread;
    private static java.util.concurrent.ExecutorService asideThread;

    /** Whether {@code src}'s pair is still being proved (client thread). */
    public static boolean isProving(RouteNode src) {
        return PROVING.contains(src);
    }

    private static java.util.concurrent.ExecutorService proofThread() {
        if (proofThread == null) {
            proofThread = worker("killer560smod-pathproof", Thread.MIN_PRIORITY);
        }
        return proofThread;
    }

    private static java.util.concurrent.ExecutorService worker(String name, int priority) {
        return java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            t.setPriority(priority);
            return t;
        });
    }

    /**
     * Runs the rest of a proof on the path-proof thread (one at a time) and saves the shorter route if both nodes
     * still stand where they did. Client thread.
     */
    private static void prove(Route route, RouteCoords.Frame frame, RouteNode src, EtherwarpPathfinder.Prover prover,
                              double range, double fx, double fy, double fz, double tx, double ty, double tz,
                              BlockPos goal, boolean airy, int a, int b) {
        EtherwarpPathfinder.Prover old = PROVERS.put(src, prover);
        if (old != null) {
            old.cancel();
        }
        PROVING.add(src);
        Minecraft client = Minecraft.getInstance();
        long t0 = System.currentTimeMillis();
        proofThread().submit(() -> {
            List<EtherwarpPathfinder.Node> shorter = null;
            try {
                shorter = prover.run();
            } catch (Throwable e) {
                LOGGER.warn("[AutoRoutes] Path proof failed: {}", e.toString());
            }
            List<EtherwarpPathfinder.Node> found = shorter;
            long took = System.currentTimeMillis() - t0;
            client.execute(() -> {
                if (PROVERS.get(src) != prover) {
                    LOGGER.info("[RoutePlan] proof of path #{} -> #{} dropped after {} ms: a newer plan took over", a, b, took);
                    return;   // a newer plan of this pair took over
                }
                PROVERS.remove(src);
                PROVING.remove(src);
                if (!prover.proven()) {
                    LOGGER.info("[RoutePlan] proof of path #{} -> #{} canceled after {} ms (pair moved, or world change)",
                            a, b, took);
                    return;   // canceled: the pair moved or went
                }
                RouteNode dest = route.pathDestination(src);
                boolean same = dest != null && route.indexOf(src) >= 0 && Math.abs(src.x - fx) < 0.002
                        && Math.abs(src.y - fy) < 0.002 && Math.abs(src.z - fz) < 0.002 && Math.abs(dest.x - tx) < 0.002
                        && Math.abs(dest.y - ty) < 0.002 && Math.abs(dest.z - tz) < 0.002;
                if (!same) {
                    LOGGER.info("[RoutePlan] proof of path #{} -> #{} discarded after {} ms: a node moved or was deleted"
                            + " while it ran", a, b, took);
                    return;
                }
                if (found != null) {
                    String why = save(route, frame, src, found, range, fx, fy, fz, tx, ty, tz, goal, airy);
                    if (why != null) {
                        AutoRoutesFeature.chatBad("Path #" + a + " -> #" + b + ": the proved route could not be saved: "
                                + why + ".");
                        return;
                    }
                }
                LOGGER.info("[AutoRoutes] Path #{} -> #{} proved in the background after {} ms: {} warp(s), the fewest"
                        + " there are (proved)", a, b, took, src.pathHops.size());
                if (src.pathHops.isEmpty()) {
                    AutoRoutesFeature.chatBad("Path #" + a + " -> #" + b + ": no etherwarp path (proved).");
                } else {
                    AutoRoutesFeature.chat(ModChat.text("Path "), ModChat.value("#" + a + " -> #" + b),
                            ModChat.text(": " + src.pathHops.size() + " warp(s) saved"),
                            ModChat.dim(" (fewest possible, proved in " + took + " ms)"));
                }
            });
        });
    }

    /** A saved plan holding a warp no look can land, and the warps flown instead. Memory only: the file is his. */
    private record Repair(List<RouteNode.PathHop> saved, List<RouteNode.PathHop> flown) {
    }

    private static final java.util.Map<RouteNode, Repair> REPAIRS = new java.util.IdentityHashMap<>();

    /**
     * Run when a room is entered and when its route starts: a pair whose saved warps cannot all land (planned while a
     * wall or its chunks were not there) is planned again from the first dead one, ahead of the node firing.
     */
    static void repair(Route route, RouteCoords.Frame frame) {
        if (route == null || frame == null || Minecraft.getInstance().level == null
                || com.killer560.hub.autotrap.AutoTrap.isTrapRoom(route.roomName())) {
            return;
        }
        for (RouteNode n : route.nodes()) {
            if (n.type != RouteNode.Type.PATH || !valid(route, n)) {
                continue;
            }
            RouteNode to = route.pathDestination(n);
            roundAhead(route, frame, n, n.pathHops, blockUnder(frame, to));
            Repair known = REPAIRS.get(n);
            if (known != null && known.saved().equals(n.pathHops)) {
                continue;
            }
            java.util.Set<Long> air = breakerAir(route, frame, n);
            int dead = deadHop(frame, n.pathHops, air);
            if (dead < 0) {
                continue;
            }
            List<RouteNode.PathHop> saved = List.copyOf(n.pathHops);
            REPAIRS.put(n, new Repair(saved, null));   // asked once
            int number = route.indexOf(n) + 1;
            LOGGER.info("[RoutePlan] path #{} in {}: no look can land saved warp {} of {} - planning from it now (not saved)",
                    number, route.roomName(), dead + 1, saved.size());
            repairFrom(frame, route.pathDestination(n), n, number, saved, dead, air);
        }
    }

    /** Plans {@code saved}'s warps again from warp {@code from}'s spot; with no way from there, from the node's own. */
    private static void repairFrom(RouteCoords.Frame frame, RouteNode dest, RouteNode n, int number,
                                   List<RouteNode.PathHop> saved, int from, java.util.Set<Long> air) {
        RouteNode.PathHop h = saved.get(from);
        planAside(frame, dest, RouteCoords.toReal(frame, h.ox(), h.oy(), h.oz()), saved.size() - from + REPAIR_EXTRA, air,
                found -> {
            if (found == null || deadHop(frame, found, air) >= 0) {
                LOGGER.info("[RoutePlan] path #{}: no other way found from warp {} - the saved warps stay", number, from + 1);
                Repair now = REPAIRS.get(n);
                if (from > 0 && now != null && now.flown() == null && now.saved().equals(saved)) {
                    repairFrom(frame, dest, n, number, saved, 0, air);
                }
                return;
            }
            List<RouteNode.PathHop> flown = new ArrayList<>(saved.subList(0, from));
            flown.addAll(found);
            REPAIRS.put(n, new Repair(saved, List.copyOf(flown)));
            LOGGER.info("[RoutePlan] path #{}: {} warp(s) ready in place of the {} saved", number, flown.size(), saved.size());
        });
    }

    /** Whether {@code src}'s saved warps were found unable to land: a hold on them is planned round at once. */
    static boolean knownDead(RouteNode src) {
        Repair r = REPAIRS.get(src);
        return r != null && r.saved().equals(src.pathHops);
    }

    /** Warps planned on the spot for a known dead pair (a boom had opened the way): the next flight takes them unheld. */
    static void remember(RouteNode src, List<RouteNode.PathHop> flown) {
        if (knownDead(src)) {
            REPAIRS.put(src, new Repair(List.copyOf(src.pathHops), List.copyOf(flown)));
        }
    }

    /** The warps to fly in place of {@code src}'s saved ones, or null to fly those (also once they can land again). */
    static List<RouteNode.PathHop> repaired(Route route, RouteCoords.Frame frame, RouteNode src) {
        Repair r = REPAIRS.get(src);
        return r == null || r.flown() == null || !r.saved().equals(src.pathHops)
                || deadHop(frame, src.pathHops, breakerAir(route, frame, src)) < 0 ? null : r.flown();
    }

    /** The warps found in place of {@code src}'s saved ones, whether those can land by now or not; null for none. */
    static List<RouteNode.PathHop> replacement(RouteNode src) {
        Repair r = REPAIRS.get(src);
        return r == null || !r.saved().equals(src.pathHops) ? null : r.flown();
    }

    /** Ways round a crusher's sweep by {from, onto}; empty while planned or when there is none. Memory only. */
    private static final java.util.Map<List<Object>, List<RouteNode.PathHop>> ROUNDS = new java.util.HashMap<>();

    /**
     * The warps from {@code from} onto {@code goal} that keep out of every crusher's sweep, or null while there are none.
     * The first ask starts the search on the planner thread. Client thread.
     */
    static List<RouteNode.PathHop> roundWall(Route route, RouteCoords.Frame frame, RouteNode src, Vec3 from,
                                             BlockPos goal, int left) {
        List<Object> key = List.of(from, goal);
        List<RouteNode.PathHop> got = ROUNDS.get(key);
        if (got != null) {
            return got.isEmpty() ? null : got;
        }
        if (ROUNDS.size() > 256) {
            ROUNDS.clear();
        }
        ROUNDS.put(key, List.of());
        Minecraft client = Minecraft.getInstance();
        DungeonLayout layout = DungeonLayout.capture();
        double range = ClearExecutor.hopRange();
        java.util.Set<Long> air = breakerAir(route, frame, src);
        long asked = System.currentTimeMillis();
        ClearExecutor.onPlannerSlice(() -> {
            long began = System.currentTimeMillis();
            List<EtherwarpPathfinder.Node> path = null;
            try {
                path = EtherwarpPathfinder.searchIn(from, goal, left + REPAIR_EXTRA, layout, range, g -> {
                    EtherSearch.Grid open = AirOverride.wrap(g, air);
                    // A sweep is a wall here, so no line passes it and nothing lands in it.
                    return (x, y, z) -> com.killer560.hub.crushers.CrusherField.swept(x, y, z) ? EtherSearch.BLACKLIST
                            : open.flags(x, y, z);
                }, EtherwarpPathfinder.PATH_EXACT_NANOS);
            } catch (Throwable e) {
                LOGGER.warn("[AutoRoutes] Path search round a crusher failed: {}", e.toString());
            }
            List<EtherwarpPathfinder.Node> result = path;
            client.execute(() -> {
                List<RouteNode.PathHop> hops = new ArrayList<>();
                if (result != null && !result.isEmpty() && ROUNDS.containsKey(key)
                        && buildHops(frame, result, range, goal, !air.isEmpty(), hops) == null) {
                    ROUNDS.put(key, hops);
                }
                LOGGER.info("[RoutePlan] a way round the crusher from {} to {}: {} warp(s), {} ms queued, {} ms searched",
                        fmt(from), goal.toShortString(), ROUNDS.getOrDefault(key, List.of()).size(), began - asked,
                        System.currentTimeMillis() - began);
            });
        });
        return null;
    }

    /** Asks early for the way round every one of {@code hops} whose line a sweep crosses. */
    static void roundAhead(Route route, RouteCoords.Frame frame, RouteNode src, List<RouteNode.PathHop> hops, BlockPos end) {
        if (end == null || !com.killer560.hub.crushers.CrusherField.any()) {
            return;
        }
        for (int i = 0; i < hops.size(); i++) {
            RouteNode.PathHop h = hops.get(i);
            Vec3 from = RouteCoords.toReal(frame, h.ox(), h.oy(), h.oz());
            if (com.killer560.hub.crushers.CrusherField.crosses(from.add(0, TeleportUtils.eyeHeight(true), 0),
                    RouteCoords.toReal(frame, h.lx(), h.ly(), h.lz()))) {
                roundWall(route, frame, src, from, goalFor(end), hops.size() - i);
            }
        }
    }

    /** Drops the repairs (the routes were reloaded, or the world changed). */
    static void forgetRepairs() {
        REPAIRS.clear();
        ROUNDS.clear();
        GateWays.forget();
    }

    /** {@link #deadHop}: a warp's line crosses a chunk that is not loaded. */
    static final int NOT_LOADED = -2;

    /** The first of {@code hops} no look from its own spot lands although its block is there; -1 for none, or {@link #NOT_LOADED}. */
    static int deadHop(RouteCoords.Frame frame, List<RouteNode.PathHop> hops, java.util.Set<Long> air) {
        net.minecraft.world.level.Level level = Minecraft.getInstance().level;
        double range = ClearExecutor.hopRange() + 1.0;
        for (int i = 0; i < hops.size(); i++) {
            RouteNode.PathHop h = hops.get(i);
            BlockPos t = RouteCoords.toRealBlock(frame, h.target());
            Vec3 eye = RouteCoords.toReal(frame, h.ox(), h.oy(), h.oz()).add(0, TeleportUtils.eyeHeight(true), 0);
            int x = net.minecraft.util.Mth.floor(eye.x);
            int z = net.minecraft.util.Mth.floor(eye.z);
            if (level == null || !com.killer560.hub.util.ClientChunks.allLoaded(level, Math.min(x, t.getX()),
                    Math.min(z, t.getZ()), Math.max(x, t.getX()), Math.max(z, t.getZ()))) {
                return NOT_LOADED;
            }
            if (!EtherwarpPathfinder.canLand(level, air, eye, RouteCoords.toRealYaw(frame, h.yaw()), h.pitch(), t,
                    range)) {
                return i;
            }
        }
        return -1;
    }

    /** Stops every running proof (a world change); their pairs plan again when they are next needed. */
    public static void cancelProofs() {
        forgetRepairs();
        if (!PROVERS.isEmpty()) {
            LOGGER.info("[RoutePlan] canceling {} running path proof(s)", PROVERS.size());
        }
        for (EtherwarpPathfinder.Prover p : PROVERS.values()) {
            p.cancel();
        }
        PROVERS.clear();
        PROVING.clear();
    }

    /**
     * The world blocks the route's Dungeon Breaker nodes break before {@code src}'s pair flies: every DUNGEON_BREAKER
     * node that fires before {@code src} in run order (a late-added node fires where it is reached), or stacked on its
     * tile. Breaker Aura's list is not read. Client thread.
     */
    public static List<BlockPos> breakerBlocksBefore(Route route, RouteCoords.Frame frame, RouteNode src) {
        List<BlockPos> out = new ArrayList<>();
        if (route == null || frame == null || src == null) {
            return out;
        }
        for (RouteNode n : breakersBefore(route, src)) {
            for (BlockPos rel : n.breakerBlocks) {
                out.add(RouteCoords.toRealBlock(frame, rel));
            }
        }
        return out;
    }

    /** The breaker nodes that fire before {@code src}'s pair, in list order. */
    private static List<RouteNode> breakersBefore(Route route, RouteNode src) {
        List<RouteNode> out = new ArrayList<>();
        java.util.Map<RouteNode, Integer> rank = new java.util.IdentityHashMap<>();
        for (RouteNode n : route.runOrder(route.startNode(), false)) {
            rank.put(n, rank.size());
        }
        int at = rank.getOrDefault(src, -1);
        RouteNode dest = route.pathDestination(src);
        for (RouteNode n : route.nodes()) {
            if (n.type == RouteNode.Type.DUNGEON_BREAKER && (rank.getOrDefault(n, Integer.MAX_VALUE) < at || sameTile(n, src))
                    && !onArrivalTile(n, dest)) {
                out.add(n);
            }
        }
        return out;
    }

    private static boolean sameTile(RouteNode n, RouteNode o) {
        return Math.floor(n.x) == Math.floor(o.x) && Math.floor(n.z) == Math.floor(o.z) && Math.abs(n.y - o.y) < 1.0;
    }

    /** A breaker stacked on the pair's destination tile fires after the path arrives. */
    private static boolean onArrivalTile(RouteNode n, RouteNode dest) {
        return dest != null && sameTile(n, dest);
    }

    /** {@link #breakerBlocksBefore}, packed for the planner ({@code EtherSearch.pack}). */
    static java.util.Set<Long> breakerAir(Route route, RouteCoords.Frame frame, RouteNode src) {
        java.util.Set<Long> out = new java.util.HashSet<>();
        for (BlockPos p : breakerBlocksBefore(route, frame, src)) {
            out.add(com.killer560.hub.livemap.autoclear.EtherSearch.pack(p.getX(), p.getY(), p.getZ()));
        }
        return out;
    }

    /** A stamp of the breaker blocks a pair's plan assumed broken (0 for none), saved with the plan. */
    public static int breakerStamp(Route route, RouteNode src) {
        int h = 0;
        if (route == null) {
            return h;
        }
        for (RouteNode n : breakersBefore(route, src)) {
            for (BlockPos b : n.breakerBlocks) {
                h = h * 31 + b.hashCode();
            }
        }
        return h;
    }

    /**
     * Turns the planner's hops into room-relative saved warps on {@code src}. Each warp's landing is the block the plan
     * put it on (the next warp's block, the last one's {@code goal}); with no Breaker Aura blocks planned as broken
     * ({@code airy} false) each is also cast again here and must land exactly there. @return null, or why not
     */
    private static String save(Route route, RouteCoords.Frame frame, RouteNode src, List<EtherwarpPathfinder.Node> path,
                               double range, double fx, double fy, double fz, double tx, double ty, double tz,
                               BlockPos goal, boolean airy) {
        if (path == null) {
            return "the planner found no etherwarp path";
        }
        if (path.isEmpty()) {
            return SAME_BLOCK;
        }
        if (path.size() > RouteStore.MAX_PATH_HOPS) {
            return "the path needs " + path.size() + " warps, more than " + RouteStore.MAX_PATH_HOPS;
        }
        List<RouteNode.PathHop> hops = new ArrayList<>();
        String bad = buildHops(frame, path, range, goal, airy, hops);
        if (bad != null) {
            return bad;
        }
        if (route.indexOf(src) < 0) {
            return "the path node was deleted while it was planned";
        }
        src.pathHops.clear();
        src.pathHops.addAll(hops);
        src.planFromX = fx;
        src.planFromY = fy;
        src.planFromZ = fz;
        src.planToX = tx;
        src.planToY = ty;
        src.planToZ = tz;
        src.planBreakers = breakerStamp(route, src);
        src.roundToSaved();
        RouteStore.getInstance().save();
        return null;
    }

    /** The planner's nodes as room-relative hops into {@code hops}; null, or why a warp does not reach a block. */
    private static String buildHops(RouteCoords.Frame frame, List<EtherwarpPathfinder.Node> path, double range,
                                    BlockPos goal, boolean airy, List<RouteNode.PathHop> hops) {
        for (int i = 0; i < path.size(); i++) {
            EtherwarpPathfinder.Node n = path.get(i);
            BlockPos target = i + 1 < path.size() ? path.get(i + 1).pos : goal;
            Vec3 eye = new Vec3(n.x, n.y + TeleportUtils.eyeHeight(true), n.z);
            // A line through a crusher's sweep is trusted as planned: the executor waits for the slice to move on.
            if (!airy && !com.killer560.hub.crushers.CrusherField.crosses(eye, Vec3.atCenterOf(target))) {
                TeleportUtils.RaycastResult hit = TeleportUtils.getEtherPos(eye, n.yaw, n.pitch, range);
                if (hit == null || !hit.succeeded() || hit.pos() == null) {
                    return "a planned warp does not reach a block";
                }
                target = hit.pos();
            }
            hops.add(hop(frame, n.vec(), n.yaw, n.pitch, target));
        }
        return null;
    }

    /** One warp from {@code feet} onto {@code target}, room-relative. */
    static RouteNode.PathHop hop(RouteCoords.Frame frame, Vec3 feet, float yaw, float pitch, BlockPos target) {
        Vec3 o = RouteCoords.toRelative(frame, feet);
        Vec3 l = RouteCoords.toRelative(frame, new Vec3(target.getX() + 0.5, target.getY() + 1.05, target.getZ() + 0.5));
        return new RouteNode.PathHop(o.x, o.y, o.z, RouteCoords.toRelativeYaw(frame, yaw), pitch,
                RouteCoords.toRelativeBlock(frame, target), l.x, l.y, l.z);
    }

    /** {@code path}'s warps as planned, each block trusted; null for no path. */
    static List<RouteNode.PathHop> hops(RouteCoords.Frame frame, List<EtherwarpPathfinder.Node> path, BlockPos goal) {
        List<RouteNode.PathHop> out = new ArrayList<>();
        return path == null || path.isEmpty() || buildHops(frame, path, 0, goal, true, out) != null ? null : out;
    }

    private static String fmt(Vec3 v) {
        return String.format(java.util.Locale.US, "(%.2f, %.2f, %.2f)", v.x, v.y, v.z);
    }
}
