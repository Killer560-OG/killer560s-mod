package com.killer560.hub.autoroutes;

import com.killer560.hub.autosecret.AutoSecretFeature;
import com.killer560.hub.cheatutils.CheatUtilsConfig;
import com.killer560.hub.dungeonbreaker.BreakerCharges;
import com.killer560.hub.dungeonbreaker.BreakerGuard;
import com.killer560.hub.dungeonbreaker.ObsidianDig;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.autoclear.AirOverride;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.livemap.autoclear.EtherSearch;
import com.killer560.hub.livemap.autoclear.EtherwarpPathfinder;
import com.killer560.hub.livemap.autoclear.LevelEtherGrid;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.util.BlockHits;
import com.killer560.hub.util.ModLog;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * What a route can do with the 25 ticks a lever's gate stands as barriers before it is air, instead of waiting in front of
 * it: warp round it, dig past it with the Dungeon Breaker, take a later node's secret first, or run all of the route that
 * is on this side first. Each is searched off the
 * client thread while the gate falls and priced in ticks against the saved warps, which stay the choice unless one is
 * quicker ({@link #best}). Memory only: the route is never changed.
 */
final class GateWays {
    private static final Logger LOGGER = ModLog.get("killer560smod-autoroutes");
    /** What a way must save to be taken: its first look is a turn the saved warp may not need. */
    static final int MARGIN = 2;
    private static final int MOST_BLOCKS = 4;
    private static final double REACH = 4.4;
    /** As far as Secret Aura may reach, and a little more: a secret this near the route's end is one it counts on. */
    private static final double END_REACH = 4.7;
    /** Degrees between the looks that find where one more warp could stand him. */
    private static final double SWEEP = 1.25;
    private static final long SEARCH_NANOS = 250_000_000L;
    /** Twice the time for the way that most often pays, on a PC busy with other things. */
    private static final long REST_NANOS = 500_000_000L;
    private static final int MOST_WARPS = 8;
    private static final int MOST_VISITS = 3;
    private static final double[][] AIMS = {{0.5, 0.97, 0.5}, {0.5, 0.5, 0.5}, {0.15, 0.9, 0.5}, {0.85, 0.9, 0.5},
            {0.5, 0.9, 0.15}, {0.5, 0.9, 0.85}};

    /**
     * {@code out} flown, then what is done there ({@code dig}, or {@code first}'s secret; neither for a way round), then
     * {@code back}. {@code before}: ticks until {@code back} starts; {@code credit}: ticks the later visit no longer waits.
     * {@code last}: the rest of the route is run before {@code back}, and ends with this node's secret.
     */
    record Way(String what, List<RouteNode.PathHop> out, List<BlockPos> dig, RouteNode first, RouteNode last,
               List<RouteNode.PathHop> back, double before, double credit, double per) {
        double ticks(double gate) {
            return (first == null && last == null ? before : Math.max(before, gate)) + back.size() * per - credit;
        }

        boolean stops() {
            return first != null || !dig.isEmpty();
        }
    }

    /** The warps a way must beat: {@code hops} from {@code at} on, and how he flies. */
    record Trip(Route route, RouteCoords.Frame frame, RouteNode node, List<RouteNode.PathHop> hops, int at, double per,
                int landing) {
    }

    private static final Map<List<Object>, List<Way>> FOUND = new HashMap<>();

    private GateWays() {}

    static void forget() {
        FOUND.clear();
    }

    /** Ticks until the gate in {@code h}'s way is air; 0 with none in it. */
    static int left(RouteCoords.Frame frame, RouteNode.PathHop h) {
        Vec3 eye = RouteCoords.toReal(frame, h.ox(), h.oy(), h.oz()).add(0, TeleportUtils.eyeHeight(true), 0);
        Vec3 look = TeleportUtils.getLook(RouteCoords.toRealYaw(frame, h.yaw()), h.pitch());
        double far = eye.distanceTo(RouteCoords.toReal(frame, h.lx(), h.ly(), h.lz()));
        return LevelEtherGrid.gateLeft(eye, eye.add(look.scale(far)), RouteCoords.toRealBlock(frame, h.target()));
    }

    /** Ticks until the last of {@code t}'s warps lands, each waiting for the gate in its way; -1 when none is in it. */
    static double saved(Trip t) {
        double at = 0;
        boolean held = false;
        for (int i = t.at; i < t.hops.size(); i++) {
            int gate = left(t.frame, t.hops.get(i));
            held |= gate > 0;
            at = Math.max(at, gate) + t.per;
        }
        return held ? at : -1;
    }

    /** The way to take now instead of {@code t}, or null to fly it as saved. The first ask starts the searches. Client thread. */
    static Way best(Trip t) {
        double saved = saved(t);
        if (saved < 0) {
            return null;
        }
        int gate = LevelEtherGrid.gateLeft();
        Way best = null;
        List<Way> ways = new ArrayList<>(ask(t));
        Way planned = planned(t);
        if (planned != null) {
            ways.add(planned);
        }
        for (Way w : ways) {
            if (w.ticks(gate) < (best == null ? saved - MARGIN : best.ticks(gate)) && (w.dig.isEmpty() || canDig(t, w.dig))) {
                best = w;
            }
        }
        if (best != null) {
            LOGGER.info("[AutoRoutes] a gate falls in the way: {} takes about {} tick(s), waiting for it {} (not saved)", best.what,
                    Math.round(best.ticks(gate)), Math.round(saved));
        }
        return best;
    }

    /** The way round that was planned when the room was entered with the wall still up, if it came after {@code t} was loaded. */
    private static Way planned(Trip t) {
        List<RouteNode.PathHop> all = t.node.type == RouteNode.Type.PATH ? RoutePathPlanner.replacement(t.node) : null;
        if (all == null || all.size() <= t.at || !all.subList(0, t.at).equals(t.hops.subList(0, t.at))) {
            return null;
        }
        List<RouteNode.PathHop> hops = all.subList(t.at, all.size());
        return hops.stream().anyMatch(h -> left(t.frame, h) > 0) ? null : round(t, hops);
    }

    private static Way round(Trip t, List<RouteNode.PathHop> hops) {
        return new Way("going round it in " + hops.size() + " warp(s)", hops, List.of(), null, null, List.of(),
                hops.size() * t.per, 0, t.per);
    }

    /** What was found for {@code t} so far; the first ask of this gate starts the searches. Client thread. */
    static List<Way> ask(Trip t) {
        List<Object> key = List.of(System.identityHashCode(t.node), t.at, LevelEtherGrid.gateStamp());
        List<Way> found = FOUND.get(key);
        if (found != null) {
            return found;
        }
        if (FOUND.size() > 16) {
            FOUND.clear();
        }
        List<Way> ways = new ArrayList<>();
        FOUND.put(key, ways);
        Level level = Minecraft.getInstance().level;
        BlockPos goal = RouteCoords.toRealBlock(t.frame, t.hops.get(t.hops.size() - 1).target());
        Vec3 from = RouteCoords.toReal(t.frame, t.hops.get(t.at).ox(), t.hops.get(t.at).oy(), t.hops.get(t.at).oz());
        int most = (int) Math.min(MOST_WARPS, Math.ceil(saved(t) / t.per));
        double range = ClearExecutor.hopRange();
        if (spareCharges(t) > 0) {
            Set<Long> keep = keep(t);
            int blocks = Math.min(MOST_BLOCKS, spareCharges(t));
            int first = -1;
            int last = -1;
            for (int i = t.at; i < t.hops.size(); i++) {
                if (left(t.frame, t.hops.get(i)) > 0) {
                    first = first < 0 ? i : first;
                    last = i;
                }
            }
            int shut = first;
            int lastShut = last;
            if (first >= 0) {
                search(key, ways, "dig", () -> dig(level, t, shut, lastShut, keep, blocks, range));
            }
        }
        DungeonLayout layout = DungeonLayout.capture();
        Set<Long> gate = LevelEtherGrid.gateBlocks();
        for (Rest r : rests(t, level)) {
            search(key, ways, "rest", () -> {
                List<RouteNode.PathHop> out = moving(t, RoutePathPlanner.hops(t.frame, EtherwarpPathfinder.searchIn(from, r.start,
                        most, layout, range, g -> g, REST_NANOS), r.start));
                List<RouteNode.PathHop> back = out == null || out.isEmpty() ? null : moving(t, RoutePathPlanner.hops(t.frame,
                        EtherwarpPathfinder.searchIn(r.end, goal, MOST_WARPS, layout, range, g -> AirOverride.wrap(g, gate),
                                REST_NANOS), goal));
                return back == null || back.isEmpty() ? null : new Way("the rest of the route first, ending at node #"
                        + (t.route.indexOf(r.last) + 1), out, List.of(), null, r.last, back,
                        out.size() * t.per + t.landing + r.ticks, r.ticks + r.exit, t.per);
            });
        }
        for (RouteNode n : visits(t, level)) {
            BlockPos stand = RoutePathPlanner.goalFor(RoutePathPlanner.blockUnder(t.frame, n));
            double wait = Math.max(0, RouteTimes.ticks("PATH_DST+await") - RouteTimes.ticks("PATH_DST"));
            search(key, ways, "secret", () -> {
                List<RouteNode.PathHop> out = moving(t, RoutePathPlanner.hops(t.frame, EtherwarpPathfinder.searchIn(from, stand, most,
                        layout, range, g -> g, SEARCH_NANOS), stand));
                List<RouteNode.PathHop> back = out == null ? null : moving(t, RoutePathPlanner.hops(t.frame, EtherwarpPathfinder.searchIn(
                        Vec3.atBottomCenterOf(stand).add(0, 1.05, 0), goal, most, layout, range,
                        g -> AirOverride.wrap(g, gate), SEARCH_NANOS), goal));
                return back == null ? null : new Way("node #" + (t.route.indexOf(n) + 1) + "'s secret first", out, List.of(), n,
                        null, back, out.size() * t.per + t.landing + wait, wait, t.per);
            });
        }
        // Last: with no way round it searches for all of its time.
        search(key, ways, "round", () -> {
            List<EtherwarpPathfinder.Node> path = EtherwarpPathfinder.searchIn(from, goal, most, layout, range, g -> g, SEARCH_NANOS);
            List<RouteNode.PathHop> hops = moving(t, RoutePathPlanner.hops(t.frame, path, goal));
            return hops == null ? null : round(t, hops);
        });
        return ways;
    }

    /** The route's end run first: {@code last}'s warps led to {@code start}, it takes {@code ticks} and ends at {@code end};
     *  {@code exit}: ticks of {@code last}'s warps, which then are not flown. */
    private record Rest(RouteNode last, BlockPos start, Vec3 end, double ticks, double exit) {
    }

    /**
     * The places after {@code t} from which the rest of the route can go first: only waits and warps lie between (no lever and
     * no dig the rest could need), it goes nowhere through the gate, and where it ends is known. Client thread.
     */
    private static List<Rest> rests(Trip t, Level level) {
        List<Rest> out = new ArrayList<>();
        List<RouteNode> after = level == null || t.at >= t.hops.size() ? List.of() : RouteExecutor.restAfter(t.node);
        for (int i = 0; i < after.size() - 1 && out.size() < MOST_VISITS; i++) {
            RouteNode last = after.get(i);
            if (last.type != RouteNode.Type.PATH && last.type != RouteNode.Type.ETHERWARP || waitsForLever(t, level, last)) {
                break;
            }
            List<RouteNode.PathHop> exit = RouteExecutor.savedHops(last);
            List<RouteNode> done = after.subList(0, i + 1);
            List<RouteNode> rest = after.subList(i + 1, after.size());
            if (exit.isEmpty() || last.type == RouteNode.Type.PATH && !t.route.isPathSource(last)) {
                continue;
            }
            BlockPos start = RouteCoords.toRealBlock(t.frame, exit.get(exit.size() - 1).target());
            if (!start.equals(RoutePathPlanner.blockUnder(t.frame, rest.get(0)))
                    || rest.stream().anyMatch(n -> n.type == RouteNode.Type.WALK || n.type == RouteNode.Type.USE_ITEM
                    || n.type == RouteNode.Type.COMMAND || done.stream().anyMatch(n::sameTile)
                    || RouteExecutor.savedHops(n).stream().anyMatch(h -> left(t.frame, h) > 0))) {
                continue;
            }
            RouteNode ends = rest.get(rest.size() - 1);
            for (RouteNode n : rest) {
                ends = n.sameTile(ends) && !RouteExecutor.savedHops(n).isEmpty() ? n : ends;
            }
            List<RouteNode.PathHop> lead = RouteExecutor.savedHops(ends);
            Vec3 end = lead.isEmpty() || ends.type == RouteNode.Type.PATH && !t.route.isPathSource(ends)
                    ? RouteCoords.toReal(t.frame, ends.relativePos())
                    : Vec3.atBottomCenterOf(RouteCoords.toRealBlock(t.frame, lead.get(lead.size() - 1).target())).add(0, 1.05, 0);
            // No node waits for the secret he would have stood beside at the end: leaving at once would leave it behind.
            if (rest.stream().noneMatch(n -> n.awaitEnabled && RouteCoords.toReal(t.frame, n.relativePos()).distanceTo(end) < 1)
                    && secretFrom(level, end, END_REACH)) {
                continue;
            }
            // Auto Secret and Autopilot go on to another room, so there the warps out are only put off.
            out.add(new Rest(last, start, end, RouteTimes.seconds(t.route, rest) * 20,
                    Modules.installed("autoclear") && AutoSecretFeature.isRunning() ? 0 : exit.size() * t.per + t.landing));
        }
        return out;
    }

    private static boolean waitsForLever(Trip t, Level level, RouteNode n) {
        if (!n.awaitEnabled) {
            return false;
        }
        BlockPos at = BlockPos.containing(RouteCoords.toReal(t.frame, n.relativePos()).add(0, 1.6, 0));
        for (BlockPos b : BlockPos.betweenClosed(at.offset(-5, -5, -5), at.offset(5, 5, 5))) {
            if (level.getBlockState(b).getBlock() instanceof LeverBlock) {
                return true;
            }
        }
        return false;
    }

    private static void search(List<Object> key, List<Way> ways, String kind, Supplier<Way> search) {
        ClearExecutor.onPlannerSlice(() -> {
            long began = System.nanoTime();
            Way got = null;
            try {
                got = search.get();
            } catch (RuntimeException e) {
                LOGGER.warn("[AutoRoutes] {} search past a gate failed: {}", kind, e.toString());
            }
            Way way = got;
            Minecraft.getInstance().execute(() -> {
                if (way != null && FOUND.get(key) == ways) {
                    ways.add(way);
                }
                LOGGER.info("[RoutePlan] past the falling gate, {}: {} ({} ms)", kind, way == null ? "none" : way.what,
                        (System.nanoTime() - began) / 1_000_000L);
            });
        });
    }

    /** Charges left once every breaker node still to come has its blocks. */
    private static int spareCharges(Trip t) {
        var player = Minecraft.getInstance().player;
        int slot = player == null ? -1 : ItemIdentity.findHotbarSlotById(player, ItemIdentity.BREAKER_ID);
        ItemStack stack = slot < 0 ? ItemStack.EMPTY : player.getInventory().getItem(slot);
        if (slot < 0 || !BreakerCharges.hasCharges(stack)) {
            return 0;
        }
        int later = 0;
        for (RouteNode n : RouteExecutor.unfired()) {
            later += n.type == RouteNode.Type.DUNGEON_BREAKER ? n.breakerBlocks.size() : 0;
        }
        return BreakerCharges.charges(stack) - later;
    }

    private static boolean canDig(Trip t, List<BlockPos> blocks) {
        Level level = Minecraft.getInstance().level;
        return level != null && spareCharges(t) >= blocks.size()
                && blocks.stream().noneMatch(b -> level.getBlockState(b).isAir() || BreakerGuard.protects(level, b));
    }

    /** Blocks the route stands or lands on. */
    private static Set<Long> keep(Trip t) {
        Set<Long> keep = new HashSet<>();
        for (RouteNode n : t.route.nodes()) {
            keep.add(pack(RoutePathPlanner.blockUnder(t.frame, n)));
            for (RouteNode.PathHop h : n.pathHops) {
                keep.add(pack(RouteCoords.toRealBlock(t.frame, h.target())));
            }
        }
        return keep;
    }

    private static long pack(BlockPos b) {
        return EtherSearch.pack(b.getX(), b.getY(), b.getZ());
    }

    /**
     * The quickest place to dig past the gate from: a spot the saved warps pass before it, or one warp off such a spot, from
     * which a crouched look onto a landing behind the gate meets only a few blocks in reach. {@code first} and {@code last}: the
     * first and last warps the gate stands in. Planner thread.
     */
    private static Way dig(Level level, Trip t, int first, int last, Set<Long> keep, int most, double range) {
        double base = RouteTimes.ticks("DUNGEON_BREAKER");
        boolean burst = AutoRoutesConfig.getInstance().breakBurst();
        EtherSearch.Grid world = TeleportUtils.grid(level);
        EtherSearch warp = new EtherSearch(world);
        Set<Long> dug = new HashSet<>();
        EtherSearch through = new EtherSearch((x, y, z) -> !dug.isEmpty() && dug.contains(EtherSearch.pack(x, y, z))
                ? EtherSearch.PASSABLE | EtherSearch.AIR : world.flags(x, y, z));
        Way best = null;
        double bestTicks = Double.MAX_VALUE;
        Set<Long> seen = new HashSet<>();
        double[] look = new double[3];
        for (int i = t.at; i <= first; i++) {
            RouteNode.PathHop h = t.hops.get(i);
            Vec3 spot = RouteCoords.toReal(t.frame, h.ox(), h.oy(), h.oz());
            List<RouteNode.PathHop> out = t.hops.subList(t.at, i);
            List<BlockPos> landings = new ArrayList<>();
            landings.add(null);
            double ey = spot.y + EtherSearch.SNEAK_EYE;
            BlockPos floor = under(spot);
            for (double pitch = -88; pitch < 90; pitch += step(pitch)) {
                for (double yaw = -180; yaw < 180; yaw += SWEEP / Math.cos(Math.toRadians(pitch))) {
                    EtherSearch.look((float) yaw, (float) pitch, look);
                    if (warp.cast(spot.x, ey, spot.z, spot.x + look[0] * range, ey + look[1] * range, spot.z + look[2] * range)
                            == EtherSearch.LANDS && !floor.equals(new BlockPos(warp.hitX, warp.hitY, warp.hitZ))
                            && seen.add(EtherSearch.pack(warp.hitX, warp.hitY, warp.hitZ))) {
                        landings.add(new BlockPos(warp.hitX, warp.hitY, warp.hitZ));
                    }
                }
            }
            for (BlockPos on : landings) {
                Vec3 feet = on == null ? spot : new Vec3(on.getX() + 0.5, on.getY() + 1.05, on.getZ() + 0.5);
                int warps = out.size() + (on == null ? 0 : 1);
                for (int j = last; j < t.hops.size(); j++) {
                    BlockPos to = RouteCoords.toRealBlock(t.frame, t.hops.get(j).target());
                    double open = warps * t.per + (warps > 0 ? t.landing : 0) + base + (t.hops.size() - j) * t.per;
                    if (open >= bestTicks) {
                        continue;
                    }
                    List<BlockPos> blocks = null;
                    double ticks = 0;
                    for (List<BlockPos> set : cuts(level, through, dug, keep, feet, to, most, range)) {
                        ticks = open + (burst ? 0 : set.size() - 1) + set.size() * 0.01;
                        if (ticks >= bestTicks) {
                            break;
                        }
                        dug.clear();
                        set.forEach(b -> dug.add(pack(b)));
                        if (through.aimFirm(feet.x, feet.y + EtherSearch.SNEAK_EYE, feet.z, to.getX(), to.getY(), to.getZ(), range)) {
                            blocks = set;
                            break;
                        }
                    }
                    if (blocks == null) {
                        continue;
                    }
                    double before = open - (t.hops.size() - j) * t.per + (burst ? 0 : blocks.size() - 1);
                    List<RouteNode.PathHop> back = new ArrayList<>();
                    back.add(RoutePathPlanner.hop(t.frame, feet, through.aimYaw, through.aimPitch, to));
                    back.addAll(t.hops.subList(j + 1, t.hops.size()));
                    List<RouteNode.PathHop> there = new ArrayList<>(out);
                    if (on != null) {
                        if (!warp.aimFirm(spot.x, ey, spot.z, on.getX(), on.getY(), on.getZ(), range)) {
                            continue;
                        }
                        there.add(RoutePathPlanner.hop(t.frame, spot, warp.aimYaw, warp.aimPitch, on));
                        // With the sneak just pressed the warp goes a tick sooner where one look lands from both eyes.
                        if (i == t.at && !bothEyes(warp, spot, on, range)) {
                            ticks += 0.5;
                            if (ticks >= bestTicks) {
                                continue;
                            }
                        }
                    }
                    bestTicks = ticks;
                    best = new Way("digging " + blocks.size() + " block(s) beside it " + warps + " warp(s) from here", there, blocks,
                            null, null, back, before, 0, t.per);
                }
            }
        }
        return best;
    }

    /** Degrees to the next look down: far floors are thin from here, a block 17 away no more than a quarter of a degree. */
    private static double step(double pitch) {
        double sin = Math.sin(Math.toRadians(pitch));
        return pitch < 1 ? SWEEP : Math.clamp(Math.toDegrees(0.8 * sin * sin / EtherSearch.SNEAK_EYE), 0.05, SWEEP);
    }

    /** Whether {@code warp}'s look onto {@code on} from the crouched eye, or one worked out for the standing eye, does from both. */
    private static boolean bothEyes(EtherSearch warp, Vec3 feet, BlockPos on, double range) {
        double low = feet.y + EtherSearch.SNEAK_EYE;
        double high = feet.y + TeleportUtils.eyeHeight(false);
        int x = on.getX();
        int y = on.getY();
        int z = on.getZ();
        return warp.holds(feet.x, high, feet.z, warp.aimYaw, warp.aimPitch, x, y, z, range)
                || warp.aimFirm(feet.x, high, feet.z, x, y, z, range)
                && warp.holds(feet.x, low, feet.z, warp.aimYaw, warp.aimPitch, x, y, z, range);
    }

    private static BlockPos under(Vec3 feet) {
        return BlockPos.containing(feet.x, feet.y - 0.3, feet.z);
    }

    /** {@code hops}, or null with a warp onto its own floor in it: that one only lifts him 0.05, too little to rely on. */
    private static List<RouteNode.PathHop> moving(Trip t, List<RouteNode.PathHop> hops) {
        return hops == null || hops.stream().anyMatch(h -> under(RouteCoords.toReal(t.frame, h.ox(), h.oy(), h.oz()))
                .equals(RouteCoords.toRealBlock(t.frame, h.target()))) ? null : hops;
    }

    /** The sets of blocks whose digging from {@code feet} opens a line onto {@code to}, the fewest blocks first. */
    private static List<List<BlockPos>> cuts(Level level, EtherSearch through, Set<Long> dug, Set<Long> keep, Vec3 feet, BlockPos to,
                                             int most, double range) {
        Vec3 eye = feet.add(0, EtherSearch.SNEAK_EYE, 0);
        if (eye.distanceToSqr(Vec3.atCenterOf(to)) > range * range) {
            return List.of();
        }
        Set<List<BlockPos>> out = new LinkedHashSet<>();
        for (double[] a : AIMS) {
            List<BlockPos> blocks = new ArrayList<>();
            dug.clear();
            while (through.cast(eye.x, eye.y, eye.z, to.getX() + a[0], to.getY() + a[1], to.getZ() + a[2]) != EtherSearch.MISS) {
                BlockPos hit = new BlockPos(through.hitX, through.hitY, through.hitZ);
                if (hit.equals(to)) {
                    if (!blocks.isEmpty()) {
                        out.add(blocks);
                    }
                    break;
                }
                if (blocks.size() >= most || BlockHits.boxDistanceSq(eye, hit) > REACH * REACH
                        || keep.contains(pack(hit)) || !diggable(level, hit)) {
                    break;
                }
                blocks.add(hit);
                dug.add(pack(hit));
            }
        }
        List<List<BlockPos>> sorted = new ArrayList<>(out);
        sorted.sort(Comparator.comparingInt(List::size));
        return sorted;
    }

    private static boolean diggable(Level level, BlockPos at) {
        BlockState s = level.getBlockState(at);
        Block b = s.getBlock();
        return s.getDestroySpeed(level, at) >= 0 && !s.hasBlockEntity() && !ObsidianDig.isObsidian(s)
                && !(b instanceof LeverBlock) && !(b instanceof PistonBaseBlock) && !(b instanceof PistonHeadBlock)
                && b != Blocks.POLISHED_GRANITE && b != Blocks.DISPENSER
                && !(level.getBlockState(at.above()).getBlock() instanceof FallingBlock);
    }

    /** Whether a chest or skull not taken yet is in {@code reach} and in sight of someone standing at {@code feet}. */
    private static boolean secretFrom(Level level, Vec3 feet, double reach) {
        Vec3 eye = feet.add(0, TeleportUtils.eyeHeight(false), 0);
        BlockPos at = BlockPos.containing(eye);
        for (BlockPos b : BlockPos.betweenClosed(at.offset(-5, -5, -5), at.offset(5, 5, 5))) {
            if (level.getBlockState(b).hasBlockEntity() && BreakerGuard.isSecretBlock(level, b)
                    && !RouteRunMemory.gotNear("block", Vec3.atCenterOf(b), 1.0)
                    && BlockHits.boxDistanceSq(eye, b) <= reach * reach && BlockHits.exposedSurface(level, b, eye) != null) {
                return true;
            }
        }
        return false;
    }

    /** Later nodes waiting for a secret Secret Aura can take now: a chest or skull seen from the node's own spot. */
    private static List<RouteNode> visits(Trip t, Level level) {
        List<RouteNode> out = new ArrayList<>();
        if (level == null || !CheatUtilsConfig.getInstance().isSecretAuraEnabled()) {
            return out;
        }
        RouteNode end = t.route.pathDestination(t.node);
        for (RouteNode n : RouteExecutor.unfired()) {
            if (n == t.node || n == end || !n.awaitEnabled || n.awaitCondition != RouteNode.AwaitCondition.SECRET || n.awaitAmount > 1
                    || n.type == RouteNode.Type.CRYPT || n.type == RouteNode.Type.BAT
                    || RouteRunMemory.metThisRun(RouteRunMemory.nodeKey(t.route, n))) {
                continue;
            }
            if (secretFrom(level, RouteCoords.toReal(t.frame, n.relativePos()), REACH)) {
                out.add(n);
            }
            if (out.size() >= MOST_VISITS) {
                break;
            }
        }
        return out;
    }
}
