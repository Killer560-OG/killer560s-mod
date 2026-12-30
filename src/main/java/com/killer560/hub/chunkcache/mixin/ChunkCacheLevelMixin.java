package com.killer560.hub.chunkcache.mixin;

import com.killer560.hub.chunkcache.ChunkCacheManager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Keeps collision vanilla: {@code getChunkForCollisions} must return null for unloaded terrain, or entities and
 * particles at the storage edge would collide with chunks the client only remembers.
 * <p>Priority above 1000: a common performance mod replaces this method at 1000, and Mixin refuses an injector of the same
 * priority there.
 */
@Mixin(value = Level.class, priority = 1100)
public abstract class ChunkCacheLevelMixin {

    @WrapOperation(method = "getChunkForCollisions",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/Level;getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;"),
            require = 0)
    private ChunkAccess killer560smod$vanillaChunkOnly(Level level, int x, int z, ChunkStatus status, boolean load,
            Operation<ChunkAccess> original) {
        return ChunkCacheManager.vanillaGetChunk(level, x, z, status, load);
    }
}
