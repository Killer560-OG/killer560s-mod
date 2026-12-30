package com.killer560.hub.livemap.autoclear;

import com.killer560.hub.autoroutes.RouteCoords;
import com.killer560.hub.dungeonbreaker.BreakerGuard;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.util.DigAim;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Known ways from the top of a tall room down to each of its doors. A search down one takes many ticks (the room's levers
 * and booms leave the floor graph cold right when he leaves) and settles for half as many warps again as there need be.
 * Every warp and dig is worked out on the live blocks when the way is asked for: one that does not hold is not offered.
 */
final class TallExit {

    /** {@code end}: the doorway stand the last hop lands on. */
    record Way(List<ClearNode> hops, BlockPos end, int digs) {
    }

    /** Room-relative height the ways start from: lower down the planner is quick and at least as short. */
    private static final int TOP_Y = 100;
    /** A stand joined from where he is may be this much higher: past it the way would climb back up first. */
    private static final int MAX_CLIMB = 4;

    /**
     * Landing blocks in order, room-relative, the last one the doorway's floor two blocks inside the door; {@code !} is a
     * block to dig from the stand before the next hop. The dug ways hold at 57 blocks of range, the others need the tuners.
     */
    private static final Map<String, String[]> WAYS = Map.of("Supertall", new String[]{
            "36,140,49 24,140,39 32,116,23 !32,116,24 30,94,33 !31,94,33 45,72,33 60,80,23 15,68,3 15,68,1",
            "36,140,49 24,140,39 32,116,23 !32,116,24 30,94,33 !31,94,33 45,72,33 54,68,11 47,68,1",
            "36,140,49 24,140,39 32,116,23 !32,116,24 30,94,33 !31,94,33 44,72,32 49,78,7 16,68,9 1,68,15",
            "36,140,49 24,140,39 32,116,23 !32,116,24 30,94,33 !31,94,33 44,72,29 59,79,55 4,68,48 1,68,47",
            "36,140,49 24,140,39 32,116,23 !32,116,24 30,94,33 !31,94,33 45,72,29 61,68,15",
            "36,140,49 24,140,39 29,116,23 !29,116,24 27,94,32 !28,94,32 42,72,29 61,68,47",
            "36,140,49 24,140,39 32,116,23 !32,116,24 30,94,33 !31,94,33 45,72,29 55,78,53 10,68,48 15,68,61",
            "36,140,49 24,140,39 32,116,23 !32,116,24 30,94,33 !31,94,33 45,72,32 52,68,41 47,68,61",
            "21,143,54 37,140,39 28,116,13 22,131,9 12,130,7 17,124,40 3,118,28 57,94,30 25,101,2 12,98,26 22,87,31 54,69,28 60,80,23 15,68,3 15,68,1",
            "21,143,54 37,140,39 28,116,13 22,131,9 12,130,7 17,124,40 3,118,28 57,94,30 25,101,2 12,98,26 21,87,31 58,69,27 47,68,1",
            "21,143,54 37,140,39 28,116,13 22,131,9 12,130,7 17,124,40 3,118,28 57,94,30 25,101,2 12,98,25 22,87,34 53,69,26 42,75,5 1,68,15",
            "21,143,54 37,140,39 28,116,13 22,131,9 12,130,7 17,124,40 3,118,28 57,94,30 25,101,2 12,98,26 22,87,31 54,69,28 55,75,57 1,68,47",
            "21,143,54 37,140,39 28,116,13 22,131,9 12,130,7 17,124,40 3,118,28 57,94,30 25,101,2 12,98,26 22,87,31 46,72,28 61,68,15",
            "21,143,54 37,140,39 28,116,13 22,131,9 12,130,7 17,124,40 3,118,28 57,94,30 25,101,2 12,98,26 22,87,31 52,69,33 61,68,47",
            "21,143,54 37,140,39 28,116,13 22,131,9 12,130,7 17,124,40 3,118,28 57,94,30 25,101,2 12,98,25 22,87,34 53,69,26 41,75,6 2,68,15 15,68,61",
            "21,143,54 37,140,39 28,116,13 22,131,9 12,130,7 17,124,40 3,118,28 57,94,31 31,100,2 12,98,24 21,87,33 58,69,26 47,68,61"
    });

    private TallExit() {
    }

    /**
     * The quickest way out toward {@code to} that holds from {@code from} right now, or null.
     * @param digTicks ticks a dug hop takes over a chained one (its landing is seen before the dig), -1 for no digging
     */
    static Way find(Vec3 from, BlockPos to, DungeonLayout layout, double range, int digTicks) {
        int here = layout.roomAtWorld(from.x, from.z);
        String[] ways = here < 0 ? null : WAYS.get(layout.name(here));
        int[] cr = ways == null ? null : layout.clayRotation(here);
        Level level = Minecraft.getInstance().level;
        if (cr == null || level == null) {
            return null;
        }
        RouteCoords.Frame frame = new RouteCoords.Frame(layout.name(here), cr[0], cr[1], cr[2]);
        if (RouteCoords.toRelative(frame, from).y < TOP_Y) {
            return null;
        }
        BlockPos door = to;
        int room = layout.roomAtWorld(to.getX(), to.getZ());
        if (room >= 0 && room != here) {
            List<DungeonMapPathfinder.RoomStep> path = DungeonMapPathfinder.findPath(layout, here, room, false);
            if (path == null || path.isEmpty() || path.get(0).door() < 0) {
                return null;
            }
            door = DungeonLayout.doorBlock(path.get(0).door());
        }
        Way best = null;
        int ticks = Integer.MAX_VALUE;
        for (String way : ways) {
            BlockPos end = RouteCoords.toRealBlock(frame, block(way.substring(way.lastIndexOf(' ') + 1)));
            if (end.distSqr(door) > 36 || digTicks < 0 && way.indexOf('!') >= 0) {
                continue;
            }
            Way w = build(way.split(" "), frame, from, end, level, range);
            if (w != null && w.hops().size() + digTicks * w.digs() < ticks) {
                ticks = w.hops().size() + digTicks * w.digs();
                best = w;
            }
        }
        return best;
    }

    /** The way from the furthest of its stands he can warp onto from {@code from}, every hop aimed on the blocks there are. */
    private static Way build(String[] steps, RouteCoords.Frame frame, Vec3 from, BlockPos end, Level level, double range) {
        LevelEtherGrid grid = new LevelEtherGrid(level);
        EtherSearch real = new EtherSearch(grid);
        for (int k = steps.length - 2; k >= 0; k--) {
            if (steps[k].charAt(0) == '!') {
                continue;
            }
            BlockPos join = RouteCoords.toRealBlock(frame, block(steps[k]));
            if (join.getY() + 1 > from.y + MAX_CLIMB || ClearExecutor.directRefused(from, join)
                    || hop(real, from, join, range) == null) {
                continue;
            }
            List<ClearNode> hops = new ArrayList<>();
            Set<Long> dug = new HashSet<>();
            Vec3 at = from;
            BlockPos dig = null;
            for (int i = k; i < steps.length; i++) {
                if (steps[i].charAt(0) == '!') {
                    dig = RouteCoords.toRealBlock(frame, block(steps[i].substring(1)));
                    continue;
                }
                BlockPos b = RouteCoords.toRealBlock(frame, block(steps[i]));
                ClearNode.EtherNode n = hop(real, at, b, range);
                if (n == null && dig != null && breakable(level, dig)) {
                    dug.add(EtherSearch.pack(dig.getX(), dig.getY(), dig.getZ()));
                    n = hop(new EtherSearch(AirOverride.wrap(grid, dug)), at, b, range);
                    if (n != null) {
                        n.dig = dig;
                    }
                }
                if (n == null || n.dig != null && !DigAim.strikes(at, EtherSearch.SNEAK_EYE, n.yaw, n.pitch, n.dig)) {
                    return null;
                }
                dig = null;
                hops.add(n);
                at = Vec3.upFromBottomCenterOf(b, 1.05);
            }
            return new Way(hops, end, dug.size());
        }
        return null;
    }

    static boolean breakable(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return !state.isAir() && !state.hasBlockEntity() && state.getDestroySpeed(level, pos) >= 0
                && !BreakerGuard.protects(level, pos);
    }

    private static ClearNode.EtherNode hop(EtherSearch es, Vec3 from, BlockPos to, double range) {
        Vec3 eye = from.add(0, EtherSearch.SNEAK_EYE, 0);
        if (!es.aimFirm(eye.x, eye.y, eye.z, to.getX(), to.getY(), to.getZ(), range)
                && !(es.aimExact(eye.x, eye.y, eye.z, to.getX(), to.getY(), to.getZ(), range)
                && es.holds(eye.x, eye.y, eye.z, es.aimYaw, es.aimPitch, to.getX(), to.getY(), to.getZ(), range))) {
            return null;
        }
        return new ClearNode.EtherNode(from, es.aimYaw, es.aimPitch, 0xFFA500, List.of(eye, Vec3.atLowerCornerOf(to)));
    }

    private static BlockPos block(String s) {
        String[] p = s.split(",");
        return new BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
    }
}
