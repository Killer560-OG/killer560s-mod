package com.killer560.hub.util.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The loading screen waits until the section the player stands in is built, which needs all eight chunks around his. When
 * the server leaves one of those out, vanilla waits its full 30 s. This lets him in once his own chunk is there, one next
 * to it is not, and no chunk has come for 2 s.
 */
@Mixin(LevelLoadTracker.class)
public abstract class LoadingScreenMissingChunkMixin {

    @Unique private int killer560smod$chunks;
    @Unique private long killer560smod$lastChunkMs;

    @ModifyReturnValue(method = "isLevelReady", at = @At("RETURN"))
    private boolean killer560smod$readyWithGap(boolean ready) {
        Minecraft mc = Minecraft.getInstance();
        if (ready || mc.level == null || mc.player == null) {
            return ready;
        }
        ClientChunkCache chunks = mc.level.getChunkSource();
        long now = Util.getMillis();
        if (chunks.getLoadedChunksCount() != killer560smod$chunks) {
            killer560smod$chunks = chunks.getLoadedChunksCount();
            killer560smod$lastChunkMs = now;
        }
        int x = mc.player.getBlockX() >> 4;
        int z = mc.player.getBlockZ() >> 4;
        if (now - killer560smod$lastChunkMs < 2000 || !chunks.hasChunk(x, z)) {
            return false;
        }
        for (int i = 0; i < 9; i++) {
            if (!chunks.hasChunk(x + i % 3 - 1, z + i / 3 - 1)) {
                return true;
            }
        }
        return false;
    }
}
