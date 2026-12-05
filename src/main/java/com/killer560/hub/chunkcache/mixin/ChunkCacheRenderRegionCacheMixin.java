package com.killer560.hub.chunkcache.mixin;

import com.killer560.hub.chunkcache.ChunkCacheManager;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Second half of the "renderer keeps seeing vanilla" rule (see {@link ChunkCacheRenderSectionMixin}): the section
 * copy must not read the CACHED (unlit) chunk. Selected by {@code method = "*"} on purpose: the synthetic lambda name
 * is not in the intermediary mappings and would silently match nothing in a production jar; the class has one
 * {@code Level.getChunk(II)} call site.
 */
@Mixin(RenderRegionCache.class)
public abstract class ChunkCacheRenderRegionCacheMixin {

    @WrapOperation(method = "*",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/Level;getChunk(II)Lnet/minecraft/world/level/chunk/LevelChunk;"),
            require = 0)
    private static LevelChunk killer560smod$vanillaChunkOnly(Level level, int x, int z,
            Operation<LevelChunk> original) {
        return ChunkCacheManager.vanillaGetChunk(level, x, z);
    }
}
