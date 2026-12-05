package com.killer560.hub.chunkcache.mixin;

import com.killer560.hub.chunkcache.ChunkCacheManager;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps a cached chunk's block entities alive: {@code ClientLevel.unload(LevelChunk)} starts with
 * {@code clearAllBlockEntities()}, which would leave a cached chunk answering null for every chest/skull/sign.
 * <p>
 * HEAD marks the chunk as "the one being evicted into the cache", so {@link ChunkCacheLevelChunkMixin} skips the
 * block-entity half and the map is never mutated. RETURN un-registers those block entities from the level's off-screen
 * render set and restores the map by hand only if that redirect did not apply. Both run on the client thread.
 */
@Mixin(ClientLevel.class)
public abstract class ChunkCacheClientLevelMixin {

    @Inject(method = "unload(Lnet/minecraft/world/level/chunk/LevelChunk;)V", at = @At("HEAD"), require = 0)
    private void killer560smod$captureBlockEntities(LevelChunk chunk, CallbackInfo ci) {
        ChunkCacheManager.beforeUnload(chunk);
    }

    @Inject(method = "unload(Lnet/minecraft/world/level/chunk/LevelChunk;)V", at = @At("RETURN"), require = 0)
    private void killer560smod$restoreBlockEntities(LevelChunk chunk, CallbackInfo ci) {
        ChunkCacheManager.afterUnload(chunk);
    }
}
