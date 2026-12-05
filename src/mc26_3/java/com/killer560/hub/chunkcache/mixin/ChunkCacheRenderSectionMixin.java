package com.killer560.hub.chunkcache.mixin;

import com.killer560.hub.chunkcache.ChunkCacheManager;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Keeps the terrain renderer on vanilla's answer. {@code SectionUpdateTracker.doesChunkExistAt} gates section building
 * on {@code getChunk(x, z, FULL, false) != null && lightOnInColumn(...)}; a cached chunk has had its lighting disabled
 * by {@code ClientLevel.unload}, so letting the renderer see it would rebuild far sections as pitch-black terrain.
 * Routing this one call through a bypassing lookup keeps the rendered world identical to one without the Chunk Cache,
 * while every non-render world read still gets the cached chunk.
 *
 * <p>One copy per Minecraft version (a {@code @Mixin} target cannot come from the compat facade); a change to one
 * belongs in the other, since {@code defaultRequire: 0} makes a stale copy fail silently.
 */
@Mixin(SectionUpdateTracker.class)
public abstract class ChunkCacheRenderSectionMixin {

    @WrapOperation(method = "doesChunkExistAt",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/ClientLevel;getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;"),
            require = 0)
    private ChunkAccess killer560smod$vanillaChunkOnly(ClientLevel level, int x, int z, ChunkStatus status, boolean load,
            Operation<ChunkAccess> original) {
        return ChunkCacheManager.vanillaGetChunk(level, x, z, status, load);
    }
}
