package com.killer560.hub.autoclear;

import com.killer560.hub.dungeon.DungeonModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The King Midas altar: the gold-trimmed stone tomb a Superboom must open before the room's mob spawns.
 * Found by its blocks at any rotation: the largest horizontal run of bottom smooth stone slabs in the room (bigger than
 * any crypt lid) with a gold block directly under one of its slabs. Only ever asked inside King Midas.
 */
final class MidasAltar {

    static final String ROOM = "King Midas";

    /** Fewer slabs than this is an ordinary crypt lid (CryptScanner's MAX_LID is 20); the altar's lid is 35. */
    static final int MIN_SLABS = 21;

    private static final Direction[] HORIZONTAL = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

    private MidasAltar() {
    }

    static boolean isLidSlab(BlockState state) {
        return state.is(Blocks.SMOOTH_STONE_SLAB) && state.hasProperty(SlabBlock.TYPE)
                && state.getValue(SlabBlock.TYPE) == SlabType.BOTTOM;
    }

    /**
     * The altar's lid inside {@code bounds} ({@code [minX, minZ, maxX, maxZ]}, DungeonModel.roomWorldBounds), or null
     * when there is none standing. Only chunk sections whose palette can hold a smooth stone slab are read.
     */
    static List<BlockPos> find(Level level, int[] bounds) {
        if (level == null || bounds == null) {
            return null;
        }
        Set<BlockPos> slabs = new HashSet<>();
        for (int cx = bounds[0] >> 4; cx <= (bounds[2] >> 4); cx++) {
            for (int cz = bounds[1] >> 4; cz <= (bounds[3] >> 4); cz++) {
                if (!com.killer560.hub.util.ClientChunks.isLoaded(level, cx, cz)) {
                    continue;
                }
                var chunk = level.getChunk(cx, cz);
                int x0 = Math.max(bounds[0], cx << 4);
                int x1 = Math.min(bounds[2], (cx << 4) + 15);
                int z0 = Math.max(bounds[1], cz << 4);
                int z1 = Math.min(bounds[3], (cz << 4) + 15);
                var sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    var section = sections[i];
                    if (section == null || section.hasOnlyAir() || !section.maybeHas(MidasAltar::isLidSlab)) {
                        continue;
                    }
                    int baseY = chunk.getSectionYFromSectionIndex(i) << 4;
                    for (int x = x0; x <= x1; x++) {
                        for (int z = z0; z <= z1; z++) {
                            for (int ly = 0; ly < 16; ly++) {
                                if (isLidSlab(section.getBlockState(x & 15, ly, z & 15))) {
                                    slabs.add(new BlockPos(x, baseY + ly, z));
                                }
                            }
                        }
                    }
                }
            }
        }
        List<BlockPos> best = null;
        Set<BlockPos> left = new HashSet<>(slabs);
        while (!left.isEmpty()) {
            BlockPos seed = left.iterator().next();
            left.remove(seed);
            List<BlockPos> run = new ArrayList<>();
            ArrayDeque<BlockPos> queue = new ArrayDeque<>();
            queue.add(seed);
            while (!queue.isEmpty()) {
                BlockPos here = queue.poll();
                run.add(here);
                for (Direction d : HORIZONTAL) {
                    BlockPos next = here.relative(d);
                    if (left.remove(next)) {
                        queue.add(next);
                    }
                }
            }
            if (run.size() < MIN_SLABS || (best != null && run.size() <= best.size())) {
                continue;
            }
            boolean gold = false;
            for (BlockPos p : run) {
                if (level.getBlockState(p.below()).is(Blocks.GOLD_BLOCK)) {
                    gold = true;
                    break;
                }
            }
            if (gold) {
                best = run;
            }
        }
        return best;
    }

    /** How many of the lid's slabs are still standing. */
    static int standing(Level level, List<BlockPos> lid) {
        int n = 0;
        for (BlockPos p : lid) {
            if (level.getBlockState(p).is(Blocks.SMOOTH_STONE_SLAB)) {
                n++;
            }
        }
        return n;
    }
}
