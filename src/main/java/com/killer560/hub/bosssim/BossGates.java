package com.killer560.hub.bosssim;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * P3's three boundaries, each a GATE and a DOOR, as Hypixel changes them (the blocks are read off his captures, where the
 * two kinds never share a cell):
 * <ul>
 * <li>the gate: the cracked stone bricks and stone brick stairs of the arch, gone in one tick with "The gate has been
 * destroyed!" (a Superboom while its section is in progress, or 5 s after the section ends);</li>
 * <li>the door: barriers, iron blocks and nether brick stairs, then 4 ticks later (5 at the first) the portcullis of
 * cobblestone, cobblestone walls and nether brick fences. It opens with the later of the section's end and its gate. When
 * the section ends with the gate up, the door's iron and stairs from y 118 up go at once and the rest waits.</li>
 * </ul>
 * Over the built-in plan (no capture) a boundary is the plan's iron wall ({@link BossStations#GATES}), gone with the door.
 */
public final class BossGates {

    private static final int[][] DOORS = com.killer560.hub.dungeon.P3Gates.DOORS;
    private static final int[] PORTCULLIS_DELAY = {5, 4, 4};

    private static final Predicate<BlockState> ARCH = com.killer560.hub.dungeon.P3Gates.ARCH;
    private static final Predicate<BlockState> DOOR = com.killer560.hub.dungeon.P3Gates.DOOR;
    private static final Predicate<BlockState> PORTCULLIS = com.killer560.hub.dungeon.P3Gates.PORTCULLIS;

    private BossGates() {
    }

    private static boolean captured() {
        return "capture".equals(BossArena.source());
    }

    /** dungeon/P3Gates, which AP3 and Auto Superboom read. */
    public static boolean isGateBlock(BlockPos p, BlockState s) {
        return com.killer560.hub.dungeon.P3Gates.isGateBlock(p, s);
    }

    /** The gate (1-3) whose blocks are within 1.5 of {@code p}, or 0. */
    static int near(BlockPos p) {
        return near(p, 1.5);
    }

    public static int near(BlockPos p, double margin) {
        return com.killer560.hub.dungeon.P3Gates.near(p, margin);
    }

    public static List<BlockPos> arch(BlockGetter level, int s) {
        return com.killer560.hub.dungeon.P3Gates.arch(level, s);
    }

    public static boolean blown(BlockGetter level, int s) {
        return !"plan".equals(BossArena.source()) && arch(level, s).isEmpty();
    }

    /** Gate {@code s}'s arch goes (a capture's; the plan has none). */
    static void removeGate(ServerLevel level, int s) {
        clear(level, s, ARCH, 0);
    }

    /** Section {@code s} ended with its gate up: the door's iron and stairs from y 118 up go now. */
    static void doorTop(ServerLevel level, int s) {
        clear(level, s, st -> !st.is(Blocks.BARRIER) && DOOR.test(st), 118);
    }

    /** Door {@code s} opens: its door blocks now, the portcullis a few ticks later; the plan's iron wall goes at once. */
    static void openDoor(ServerLevel level, int s) {
        if (!captured()) {
            BossBlocks.open(level, BossStations.GATES[s - 1]);
            return;
        }
        clear(level, s, DOOR, 0);
        BossFight.later(PORTCULLIS_DELAY[s - 1], "portcullis " + s, () -> clear(level, s, PORTCULLIS, 0));
    }

    /** A fight started past boundary {@code s}: gate and door already gone. */
    static void gone(ServerLevel level, int s) {
        removeGate(level, s);
        openDoor(level, s);
        clear(level, s, PORTCULLIS, 0);
    }

    private static void clear(ServerLevel level, int s, Predicate<BlockState> what, int minY) {
        if (!captured()) {
            return;
        }
        int[] b = DOORS[s - 1];
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int y = Math.max(b[1], minY); y <= b[4]; y++) {
            for (int x = b[0]; x <= b[3]; x++) {
                for (int z = b[2]; z <= b[5]; z++) {
                    if (what.test(level.getBlockState(p.set(x, y, z)))) {
                        // No neighbor updates: a wall or fence left beside an opening keeps its shape, as Hypixel's do.
                        level.setBlock(p, BossBlocks.AIR, BossBlocks.FLAGS);
                    }
                }
            }
        }
    }
}
