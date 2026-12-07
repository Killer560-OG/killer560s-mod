package com.killer560.hub.dungeon;

import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.Set;

/** The six levers of the F7/M7 P3 S2 Lights device; every other lever clicker leaves them alone. */
public final class LightsLevers {

    public static final List<BlockPos> ALL = List.of(
            new BlockPos(62, 136, 142), new BlockPos(58, 136, 142),   // top corners
            new BlockPos(60, 135, 142), new BlockPos(60, 134, 142),   // middle
            new BlockPos(62, 133, 142), new BlockPos(58, 133, 142));  // bottom corners
    private static final Set<BlockPos> SET = Set.copyOf(ALL);

    private LightsLevers() {
    }

    public static boolean has(BlockPos pos) {
        return SET.contains(pos);
    }
}
