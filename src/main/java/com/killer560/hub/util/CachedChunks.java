package com.killer560.hub.util;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.function.BiPredicate;

/** Whether a block's chunk is loaded, or held by the Chunk Cache once that feature installs its lookup. */
public final class CachedChunks {

    private static BiPredicate<Level, BlockPos> lookup = (level, pos) -> level != null && pos != null && level.isLoaded(pos);

    private CachedChunks() {
    }

    public static void install(BiPredicate<Level, BlockPos> loadedOrCached) {
        lookup = loadedOrCached;
    }

    public static boolean isLoadedOrCached(Level level, BlockPos pos) {
        return lookup.test(level, pos);
    }
}
