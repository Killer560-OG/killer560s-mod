package com.killer560.hub.dungeon;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * P3's three boundaries as Hypixel builds them (read off his captures): each a gate (the arch) and a door with a
 * portcullis. AP3 and Auto Superboom read them here; the boss sim builds and opens them (bosssim/BossGates).
 */
public final class P3Gates {

    /** Each door's box (x1, y1, z1, x2, y2, z2), by gate index 0-2; the gate's cells are the arch's kinds inside it. */
    public static final int[][] DOORS = {{95, 115, 121, 105, 136, 124}, {16, 115, 127, 19, 136, 137}, {3, 115, 48, 13, 136, 51}};
    /** Where a Superboom finds each gate: its blocks' box. */
    private static final int[][] NEAR = {{93, 113, 121, 107, 135, 124}, {16, 114, 125, 19, 138, 139}, {1, 114, 48, 15, 138, 51}};
    public static final Predicate<BlockState> ARCH = s -> s.is(Blocks.CRACKED_STONE_BRICKS) || s.is(Blocks.STONE_BRICK_STAIRS);
    public static final Predicate<BlockState> DOOR = s -> s.is(Blocks.BARRIER) || s.is(Blocks.IRON_BLOCK)
            || s.is(Blocks.NETHER_BRICK_STAIRS);
    public static final Predicate<BlockState> PORTCULLIS = s -> s.is(Blocks.COBBLESTONE) || s.is(Blocks.COBBLESTONE_WALL)
            || s.is(Blocks.NETHER_BRICK_FENCE);

    private P3Gates() {
    }

    /** Whether {@code s} at {@code p} is one of a P3 gate's own blocks (arch, door or portcullis kinds inside a gate's box): Auto Superboom's target. */
    public static boolean isGateBlock(BlockPos p, BlockState s) {
        for (int[] b : NEAR) {
            if (p.getX() >= b[0] && p.getX() <= b[3] && p.getY() >= b[1] && p.getY() <= b[4] && p.getZ() >= b[2] && p.getZ() <= b[5]) {
                return ARCH.test(s) || DOOR.test(s) || PORTCULLIS.test(s);
            }
        }
        return false;
    }

    /** The gate (1-3) whose blocks are within {@code margin} of {@code p}, or 0 (AP3's boom asks with its reach). */
    public static int near(BlockPos p, double margin) {
        for (int i = 0; i < 3; i++) {
            int[] b = NEAR[i];
            if (p.getX() >= b[0] - margin && p.getX() <= b[3] + margin && p.getY() >= b[1] - margin && p.getY() <= b[4] + margin
                    && p.getZ() >= b[2] - margin && p.getZ() <= b[5] + margin) {
                return i + 1;
            }
        }
        return 0;
    }

    /** Gate {@code s}'s arch blocks standing now: what a Superboom blows, so AP3's boom watches only these. */
    public static List<BlockPos> arch(BlockGetter level, int s) {
        int[] b = DOORS[s - 1];
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos p : BlockPos.betweenClosed(b[0], b[1], b[2], b[3], b[4], b[5])) {
            if (ARCH.test(level.getBlockState(p))) {
                out.add(p.immutable());
            }
        }
        return out;
    }

    /** Whether gate {@code s} is already blown: no arch left (never said of a plan-built sim boss, whose gates have no arch). */
    public static boolean blown(BlockGetter level, int s) {
        return !SimHooks.planBoss() && arch(level, s).isEmpty();
    }
}
