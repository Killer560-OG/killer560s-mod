package com.killer560.hub.autosecret;

import com.killer560.hub.autoroutes.MissedSecrets;
import com.killer560.hub.autoroutes.Route;
import com.killer560.hub.autoroutes.RouteCoords;
import com.killer560.hub.autoroutes.RouteNode;
import com.killer560.hub.autoroutes.RouteStore;
import com.killer560.hub.cheatutils.SecretAuraFeature;
import com.killer560.hub.dungeon.SecretDrops;
import com.killer560.hub.dungeonbreaker.BreakerCharges;
import com.killer560.hub.dungeonbreaker.BreakerGuard;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.RoomStatus;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.pathfinding.ShortWalk;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ServerLag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * "Pick Up Missed Secrets": which of the secrets his route leaves ({@link MissedSecrets}) to get next in the room he is
 * in, and how: it is in reach, a short walk, one warp, or the Dungeon Breaker through to an item. {@link AutoSecretFeature}
 * carries the step out and asks again after each one.
 */
final class SecretFetch {

    private static final Logger LOGGER = ModLog.get("killer560smod-missedsecrets");

    /** LOOK: nothing yet, looked at again once he is on the ground. */
    enum How { WAIT, WALK, WARP, DIG, LOOK }

    /** One step toward a secret. {@code at}: where it lies now; {@code reach}: how close his feet must come. */
    record Go(How how, MissedSecrets.Secret secret, BlockPos spot, Vec3 at, double reach, boolean seen, BlockPos stand,
              ShortWalk.Plan walk, List<BlockPos> walls) {
    }

    /** As {@code AutoSecretFeature}'s own fetches: feet to an item for a pickup, to a chest's or skull's center for a click. */
    private static final double ITEM_REACH = 1.0;
    private static final double CLICK_REACH = 2.8;
    /** A landing sits about 0.05 above its block: the planned stand, exactly a reach away, still counts as there. */
    static final double LANDING_SLACK = 0.1;
    /** An item this far from its spot is still that secret (as {@link MissedSecrets} matches it). */
    private static final double ITEM_MATCH = 7.0;
    private static final double UNTRIED_SECONDS = 1.5;
    /** Recorded for a secret tried and never got: past any detour, and dear to plan a trip for. */
    private static final double FAILED_SECONDS = 30.0;
    private static final int MAX_DIG = 4;
    /** Steps one secret may take, and tries that ended without it before it is left for the run. */
    private static final int MAX_STEPS = 6;
    private static final int MAX_MISSES = 2;
    /** A detour from a finished route costing more than this is never taken. */
    private static final double MAX_DETOUR_SECONDS = 6.0;

    private static final Map<String, Integer> STEPS = new HashMap<>();
    private static final Map<String, Integer> MISSES = new HashMap<>();
    private static final Set<String> NO_WARP = new HashSet<>();
    private static final Set<String> NO_WALK = new HashSet<>();
    private static final Set<String> DUG = new HashSet<>();
    private static final Set<String> SAID = new HashSet<>();
    private static final Set<String> RELOOKED = new HashSet<>();

    /** The far Bridges chest: its route ends at 5 of 6 on purpose (the moving walls), so it is left until nothing else is. */
    private static final String LAST_ROOM = "Bridges";
    private static final BlockPos LAST_REL = new BlockPos(41, 52, 21);
    /** Nothing else is left to do: the chest held for last is wanted now. */
    static boolean lastNow;

    /** For the testkit: no warp to a secret, so the walk is what is tested. */
    private static boolean noWarpForTest;

    private SecretFetch() {
    }

    private static boolean held(MissedSecrets.Secret s) {
        return !lastNow && LAST_ROOM.equals(s.room()) && LAST_REL.equals(s.rel());
    }

    /** Where the held chest stands, in the Bridges he is in (null: nothing held here): the sweep passes it by too. */
    static BlockPos heldSpot(String room) {
        RouteCoords.Frame f = RouteCoords.Frame.current();
        return lastNow || f == null || !LAST_ROOM.equals(room) ? null : RouteCoords.toRealBlock(f, LAST_REL);
    }

    /** Whether {@code room} still has the chest that was held for last. */
    static boolean leftForLast(String room) {
        return LAST_ROOM.equals(room) && MissedSecrets.left(room).stream().anyMatch(s -> LAST_REL.equals(s.rel()));
    }

    static boolean on() {
        return AutoSecretConfig.getInstance().isMissedSecrets();
    }

    static void reset() {
        STEPS.clear();
        MISSES.clear();
        NO_WARP.clear();
        NO_WALK.clear();
        DUG.clear();
        SAID.clear();
        RELOOKED.clear();
        lastNow = false;
    }

    /**
     * The secrets of {@code room} still to get and not given up: those its route leaves, and once the route has run every
     * one not taken (all of them with no route).
     */
    static List<MissedSecrets.Secret> wanted(String room) {
        Route route = RouteStore.getInstance().forRoom(room);
        List<MissedSecrets.Secret> out = new ArrayList<>(MissedSecrets.left(room));
        if (route != null && !com.killer560.hub.autoroutes.RouteRunMemory.routeCompletedThisRun(room)) {
            out.retainAll(MissedSecrets.leaves(route));
        }
        out.removeIf(s -> held(s) || MISSES.getOrDefault(s.key(), 0) >= MAX_MISSES || STEPS.getOrDefault(s.key(), 0) >= MAX_STEPS);
        return out;
    }

    static void missed(MissedSecrets.Secret s) {
        if (MISSES.merge(s.key(), 1, Integer::sum) == MAX_MISSES) {
            MissedSecrets.fetched(s, FAILED_SECONDS);
        }
    }

    /** His inventory is full and nothing can be sold: not tried again this run, and not counted as a dear one. */
    static void noRoom(MissedSecrets.Secret s) {
        MISSES.put(s.key(), MAX_MISSES);
    }

    /** That warp landed short: not to that block again, another stand (the dig's) is still tried. */
    static void noWarp(Go go) {
        NO_WARP.add(go.secret().key() + go.stand());
    }

    static void noWalk(MissedSecrets.Secret s) {
        NO_WALK.add(s.key());
    }

    static boolean arrived(Vec3 feet, Vec3 at, double reach) {
        return feet.distanceTo(at) <= reach + LANDING_SLACK;
    }

    /**
     * An item lying under its spot's floor (his Archway item, 1.7 below) is picked up from beside the spot by Hypixel:
     * it is gone to by its spot where nothing gets him to where it lies.
     */
    static boolean sunk(Vec3 lying, BlockPos spot) {
        double dx = lying.x - spot.getX() - 0.5;
        double dz = lying.z - spot.getZ() - 0.5;
        double drop = spot.getY() - lying.y;
        return drop > 0.5 && drop <= 2.5 && dx * dx + dz * dz < 1.0;
    }

    /** Of the secrets of {@code room} still to get (given up or not), how many {@code route} never takes. */
    static long leftBy(Route route, String room) {
        List<MissedSecrets.Secret> never = MissedSecrets.leaves(route);
        return MissedSecrets.left(room).stream().filter(never::contains).count();
    }

    /** The item of the secret at {@code at} (its spot in the world) lying now, or null. */
    static ItemEntity itemOf(Level level, BlockPos at) {
        Vec3 c = Vec3.atCenterOf(at);
        ItemEntity best = null;
        for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(ITEM_MATCH),
                e -> SecretDrops.notASecretItem(e) == null)) {
            if (best == null || e.position().distanceToSqr(c) < best.position().distanceToSqr(c)) {
                best = e;
            }
        }
        return best;
    }

    /**
     * The next step to the nearest wanted secret of the room he is in, or null. {@code priced}: a detour from where he
     * stands, taken only when it costs less than {@code perSecret} seconds.
     */
    static Go next(Minecraft mc, DungeonLayout layout, RoomStatus.Room r, boolean priced, double perSecret) {
        LocalPlayer p = mc.player;
        RouteCoords.Frame f = RouteCoords.Frame.current();
        if (p == null || mc.level == null || f == null || !r.name().equals(f.roomName())) {
            return null;
        }
        Vec3 feet = p.position();
        List<MissedSecrets.Secret> wanted = wanted(r.name());
        wanted.sort(java.util.Comparator.comparingDouble(s -> feet.distanceToSqr(Vec3.atCenterOf(
                RouteCoords.toRealBlock(f, s.rel())))));
        for (MissedSecrets.Secret s : wanted) {
            BlockPos spot = RouteCoords.toRealBlock(f, s.rel());
            boolean item = s.kind() == MissedSecrets.Kind.ITEM;
            ItemEntity lying = item ? itemOf(mc.level, spot) : null;
            if (!item && (SecretAuraFeature.isDone(spot) || com.killer560.hub.util.ChestWindows.lidOpen(mc.level, spot))) {
                continue;
            }
            Vec3 at = lying != null ? lying.position() : item ? Vec3.atBottomCenterOf(spot) : Vec3.atCenterOf(spot);
            double measured = MissedSecrets.fetchSeconds(s);
            double cost = measured >= 0 ? measured : 0.5 + feet.distanceTo(at) / 40.0;   // 42 blocks in two warps, 1.0 s
            if (priced && cost > Math.min(MAX_DETOUR_SECONDS, perSecret)) {
                if (SAID.add(s.key())) {
                    LOGGER.info("[MissedSecrets] {}: {} left - about {} s against {} s a secret", r.name(), s.name(),
                            Math.round(cost * 10) / 10.0, Math.round(perSecret * 10) / 10.0);
                }
                continue;
            }
            Go go = step(mc, layout, r, s, spot, at, item ? ITEM_REACH : CLICK_REACH, lying != null);
            if (go == null && lying != null && sunk(lying.position(), spot)) {
                go = step(mc, layout, r, s, spot, Vec3.atBottomCenterOf(spot), ITEM_REACH, true);
            }
            if (go == null && !p.onGround() && RELOOKED.add(s.key())) {
                return new Go(How.LOOK, s, spot, at, ITEM_REACH, lying != null, null, null, null);
            }
            if (go != null) {
                STEPS.merge(s.key(), 1, Integer::sum);
                return go;
            }
            if (SAID.add(s.key())) {
                LOGGER.info("[MissedSecrets] {}: no way to {} from {} - left", r.name(), s.name(),
                        p.blockPosition().toShortString());
            }
        }
        return null;
    }

    private static Go step(Minecraft mc, DungeonLayout layout, RoomStatus.Room r, MissedSecrets.Secret s, BlockPos spot,
                           Vec3 at, double reach, boolean seen) {
        Vec3 feet = mc.player.position();
        if (arrived(feet, at, reach)) {
            return new Go(How.WAIT, s, spot, at, reach, seen, null, null, null);
        }
        BlockPos stand = TeleportUtils.standWithin(at, reach, feet);
        if (stand != null && layout.roomAtWorld(stand.getX() + 0.5, stand.getZ() + 0.5) != r.room()) {
            stand = null;
        }
        // On foot only where no warp gets him there.
        ShortWalk.Plan walk = stand == null || noWarpForTest || NO_WARP.contains(s.key() + stand)
                ? walk(mc, s, stand != null ? stand.above() : BlockPos.containing(at), at, reach) : null;
        if (walk != null) {
            return new Go(How.WALK, s, spot, at, reach, seen, stand, walk, null);
        }
        if (stand != null && !noWarpForTest && !NO_WARP.contains(s.key() + stand)) {
            return new Go(How.WARP, s, spot, at, reach, seen, stand, null, null);
        }
        return s.kind() == MissedSecrets.Kind.ITEM ? dig(mc, layout, r, s, spot, at, seen) : null;
    }

    private static ShortWalk.Plan walk(Minecraft mc, MissedSecrets.Secret s, BlockPos goal, Vec3 at, double reach) {
        if (NO_WALK.contains(s.key()) || !ShortWalk.mixinApplied() || !mc.player.onGround()) {
            return null;
        }
        return ShortWalk.plan(mc.level, mc.player, goal, v -> arrived(v, at, reach));
    }

    /**
     * A walled-in item: along the four ways out of its block, the first open spot behind at most {@link #MAX_DIG} blocks
     * of wall (feet and head). From that spot the Breaker opens them, farthest from the item first; another step first
     * takes him there.
     */
    private static Go dig(Minecraft mc, DungeonLayout layout, RoomStatus.Room r, MissedSecrets.Secret s, BlockPos spot,
                          Vec3 at, boolean seen) {
        if (DUG.contains(s.key())) {
            return null;
        }
        Level level = mc.level;
        LocalPlayer p = mc.player;
        BlockPos target = BlockPos.containing(at);
        BlockPos stand = null;
        List<BlockPos> walls = null;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            List<BlockPos> found = new ArrayList<>();
            for (int k = 1; k <= MAX_DIG && found.size() <= MAX_DIG; k++) {
                BlockPos c = target.relative(d, k);
                boolean feetOpen = level.getBlockState(c).getCollisionShape(level, c).isEmpty();
                boolean headOpen = level.getBlockState(c.above()).getCollisionShape(level, c.above()).isEmpty();
                if (feetOpen && headOpen && !found.isEmpty() && TeleportUtils.landable(c.below())
                        && layout.roomAtWorld(c.getX() + 0.5, c.getZ() + 0.5) == r.room()) {
                    if (walls == null || found.size() < walls.size() || found.size() == walls.size()
                            && c.distSqr(p.blockPosition()) < stand.distSqr(p.blockPosition())) {
                        stand = c;
                        walls = new ArrayList<>(found.reversed());
                    }
                    break;
                }
                if (!headOpen) {
                    found.add(c.above());
                }
                if (!feetOpen) {
                    found.add(c);
                }
            }
        }
        if (walls == null) {
            return null;
        }
        int charges = 0;
        for (int i = 0; i < 9; i++) {
            charges = Math.max(charges, BreakerCharges.charges(p.getInventory().getItem(i)));
        }
        if (charges < walls.size() + nextRouteDigs() || walls.stream().anyMatch(w -> BreakerGuard.protects(level, w))) {
            return null;
        }
        if (p.blockPosition().equals(stand)) {   // PocketBreakOut waits for the ground itself
            DUG.add(s.key());
            return new Go(How.DIG, s, spot, at, ITEM_REACH, seen, stand, null, walls);
        }
        if (!noWarpForTest && !NO_WARP.contains(s.key() + stand.below()) && TeleportUtils.standable(stand.below())) {
            return new Go(How.WARP, s, spot, Vec3.atBottomCenterOf(stand), 0.6, seen, stand.below(), null, null);
        }
        ShortWalk.Plan walk = walk(mc, s, stand, Vec3.atBottomCenterOf(stand), 0.6);
        return walk == null ? null : new Go(How.WALK, s, spot, at, ITEM_REACH, seen, stand.below(), walk, null);
    }

    /** The blocks the next planned room's route digs: those charges stay. */
    private static int nextRouteDigs() {
        AutopilotPlanner.Candidate next = Autopilot.nextInTour();
        Route route = next == null ? null : RouteStore.getInstance().forRoom(next.room());
        return route == null ? 0 : route.nodes().stream()
                .filter(n -> n.type() == RouteNode.Type.DUNGEON_BREAKER)
                .mapToInt(n -> n.breakerBlocks.size()).sum();
    }

    /** Ticks a secret is waited for at its spot: a seen one as a fetch does, an unseen item its spawn and the lag. */
    static int waitTicks(Go go, long lagMark) {
        return (go.seen() || go.secret().kind() != MissedSecrets.Kind.ITEM ? 40 : SecretSpots.ITEM_APPEAR_TICKS)
                + ServerLag.ticksSince(lagMark);
    }

    /** What fetching them takes: what each took before, else {@link #UNTRIED_SECONDS}. */
    static double seconds(String room) {
        return wanted(room).stream().mapToDouble(s -> {
            double m = MissedSecrets.fetchSeconds(s);
            return m >= 0 ? m : UNTRIED_SECONDS;
        }).sum();
    }

    /** The go-back for what {@code room}'s route left: how many there are, or 0. */
    static int count(RoomStatus.Room r) {
        return Math.min(r.unfound(), wanted(r.name()).size());
    }
}
