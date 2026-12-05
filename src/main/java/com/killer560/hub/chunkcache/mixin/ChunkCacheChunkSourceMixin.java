package com.killer560.hub.chunkcache.mixin;

import com.killer560.hub.chunkcache.ChunkCacheManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Keeps "is this chunk loaded?" a vanilla question: {@code ChunkSource.hasChunk} is {@code getChunk(...) != null} and
 * {@code Level.isLoaded} funnels into it, so without this redirect the cache would answer "loaded" for every chunk ever
 * seen. Features that want "loaded, or cached" ask {@link ChunkCacheManager#isLoadedOrCached}; block reads still see
 * cached chunks.
 */
@Mixin(ChunkSource.class)
public abstract class ChunkCacheChunkSourceMixin {

    @WrapOperation(method = "hasChunk",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/chunk/ChunkSource;getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;"),
            require = 0)
    private ChunkAccess killer560smod$vanillaChunkOnly(ChunkSource source, int x, int z, ChunkStatus status, boolean load,
            Operation<ChunkAccess> original) {
        return ChunkCacheManager.vanillaGetChunk(source, x, z, status, load);
    }
}
