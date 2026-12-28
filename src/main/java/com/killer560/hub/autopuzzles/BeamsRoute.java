package com.killer560.hub.autopuzzles;

import com.google.gson.Gson;
import com.killer560.hub.puzzlesolvers.PuzzleCoords;
import com.killer560.hub.util.ModLog;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Creeper Beams' hit order for Melee: {@code creeper-beams-plans.json} has, for every four of the solver's eleven pairs, the
 * eight lanterns in the order that takes the fewest warps from the room's door, and the block each is hit from. Two
 * lanterns hit from one block cost a tick instead of a warp. Every step is checked against the room before it is taken.
 */
final class BeamsRoute {

    private BeamsRoute() {
    }

    /** One hit: its lantern, the block he stands on (or falls from) for it, with {@code aotv} the teleport look there, and
     *  the block he etherwarps to first when there is no way straight from the last station ({@code via}, else null). */
    record Step(BlockPos lantern, BlockPos station, BlockPos via, boolean aotv, float yaw, float pitch) {
    }

    /** Room-relative. A plan is its ticks, then lantern, station, the station in between or -1, 1 for a teleport,
     *  yaw and pitch for each of the eight hits. */
    private record Data(int[][] lanterns, double[][] stations, Map<String, int[]> plans) {
    }

    /** Numbers per hit in a plan. */
    private static final int STEP = 6;

    private static CompletableFuture<Data> data;
    /** Test hook (docs/TESTING-HOOKS.md): the live order, as with no file. */
    private static boolean testLiveOrder;

    static void testLiveOrder(boolean on) {
        testLiveOrder = on;
    }

    /** Reads the file off the client thread, once. */
    static void load() {
        if (data == null) {
            data = CompletableFuture.supplyAsync(() -> {
                try (Reader r = new InputStreamReader(BeamsRoute.class.getClassLoader().getResourceAsStream(
                        "assets/killer560smod/puzzles/creeper-beams-plans.json"), StandardCharsets.UTF_8)) {
                    return new Gson().fromJson(r, Data.class);
                } catch (Exception e) {
                    ModLog.get("killer560smod-autopuzzles").warn("[AutoPuzzles] Beams: no hit order file, the live order is used", e);
                    return null;
                }
            });
        }
    }

    /** The order for the lit {@code pairs}: the cheapest four of them. Empty when there is none (or the file is not read yet). */
    static List<Step> choose(List<BlockPos[]> pairs, int[] cr) {
        Data d = data == null || testLiveOrder ? null : data.getNow(null);
        if (d == null) {
            return List.of();
        }
        List<BlockPos> world = new ArrayList<>();
        for (int[] l : d.lanterns()) {
            world.add(PuzzleCoords.real(l[0], l[1], l[2], cr));
        }
        int lit = 0;
        for (BlockPos[] p : pairs) {
            int i = world.indexOf(p[0]);
            lit |= i < 0 ? 0 : 1 << i / 2;
        }
        int[] best = null;
        for (int[] plan : d.plans().values()) {
            int needs = 0;
            for (int k = 1; k < plan.length; k += STEP) {
                needs |= 1 << plan[k] / 2;
            }
            if ((needs & ~lit) == 0 && (best == null || plan[0] < best[0])) {
                best = plan;
            }
        }
        List<Step> out = new ArrayList<>();
        if (best == null) {
            return out;
        }
        // The looks are in the room's own frame: turned with the room.
        Vec3 origin = Vec3.atCenterOf(PuzzleCoords.real(0, 70, 0, cr));
        Vec3 ax = Vec3.atCenterOf(PuzzleCoords.real(1, 70, 0, cr)).subtract(origin);
        Vec3 az = Vec3.atCenterOf(PuzzleCoords.real(0, 70, 1, cr)).subtract(origin);
        for (int k = 1; k < best.length; k += STEP) {
            double yaw = Math.toRadians(best[k + 4]);
            Vec3 way = ax.scale(-Math.sin(yaw)).add(az.scale(Math.cos(yaw)));
            out.add(new Step(world.get(best[k]), station(d, best[k + 1], cr),
                    best[k + 2] < 0 ? null : station(d, best[k + 2], cr), best[k + 3] == 1,
                    (float) Math.toDegrees(Math.atan2(-way.x, way.z)), best[k + 5]));
        }
        return out;
    }

    private static BlockPos station(Data d, int i, int[] cr) {
        double[] s = d.stations()[i];
        return PuzzleCoords.real((int) Math.floor(s[0]), (int) Math.floor(s[1] - 0.5), (int) Math.floor(s[2]), cr);
    }
}
