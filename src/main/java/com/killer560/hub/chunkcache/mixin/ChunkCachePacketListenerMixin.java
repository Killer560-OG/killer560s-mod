package com.killer560.hub.chunkcache.mixin;

import com.killer560.hub.chunkcache.ChunkCacheManager;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.level.chunk.LevelChunk;
import com.killer560.hub.util.ModLog;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Cancels the queued light update for a chunk that was dropped in between (teleports), where the lookup would find the
 * CACHED chunk and re-enable lighting for a chunk nothing else considers loaded.
 */
@Mixin(ClientPacketListener.class)
public abstract class ChunkCachePacketListenerMixin {

    @Inject(method = "enableChunkLight", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$skipLightForCachedChunk(LevelChunk chunk, int x, int z, CallbackInfo ci) {
        try {
            if (ChunkCacheManager.isActive() && !ChunkCacheManager.isLive(chunk)) {
                ci.cancel();
            }
        } catch (RuntimeException e) {
            // Runs inside packet handling: an exception would disconnect the client. Fail closed.
            ModLog.get("killer560smod-chunkcache")
                    .error("[ChunkCache] enableChunkLight hook threw", e);
        }
    }
}
