package com.killer560.hub.roomsim;

import net.minecraft.core.BlockPos;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Cracked bricks a Superboom leaves standing on Hypixel although they touch the wall it opens (waterfall-brick-1202).
 *
 * <p>The chain rule (a connected cracked run breaks whole, killer560 2026-10-14) stays; this list holds only the blocks a
 * Hypixel log PROVES were still there after the boom, so a warp or look that crosses one blocks in the sim as it does
 * there. A kept brick is never broken and never links a chain. Coordinates are CAPTURE-LOCAL, as in {@link SimRoomLevers}.
 * Waterfall (49, 44, 27): his teammate's 12-02 log shows a right click on Cracked Stone Bricks at real -152, 44, -46 after
 * its boom took 16 blocks. Three more bricks lie by the wall (49,46,27) (49,47,27) (49,47,30), but no log shows them
 * after a boom, so they still break with the chain.
 */
final class SimKeptBricks {

    private static final Map<String, int[][]> KEPT = Map.of("Waterfall", new int[][]{{49, 44, 27}});

    private SimKeptBricks() {
    }

    /** World positions of every kept brick in the rooms placed on this floor. */
    static Set<BlockPos> inWorld() {
        Set<BlockPos> out = new HashSet<>();
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            int[][] cells = KEPT.get(placed.name());
            RoomLibrary.Room room = cells == null ? null : RoomLibrary.get(placed.name());
            if (room == null) continue;
            SimRoomPuzzles.Placement p = new SimRoomPuzzles.Placement(room, placed.gridX(), placed.gridZ(),
                    placed.pasteRotation(), placed.rotation());
            for (int[] c : cells) out.add(SimRoomPuzzles.capturedPos(p, c[0], c[1], c[2]));
        }
        return out;
    }
}
