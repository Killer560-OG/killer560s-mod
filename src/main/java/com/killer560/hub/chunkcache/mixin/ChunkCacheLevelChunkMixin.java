package com.killer560.hub.chunkcache.mixin;

import com.killer560.hub.chunkcache.ChunkCacheManager;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The two halves of "a cached chunk is inert": nothing in it registers itself with the level, and its block-entity
 * map is never mutated behind a reader's back. Both are scoped by {@link ChunkCacheManager#isCacheOnly} /
 * {@link ChunkCacheManager#keepsBlockEntities}, so a chunk vanilla still owns behaves as without this mod.
 *
 * <h2>1. No tickers, no renderer registration</h2>
 * {@code addAndRegisterBlockEntity}'s gate is always true on the client, so a {@code getBlockEntity} inside a cached
 * chunk would register a ticker and an off-screen renderer entry. Canceling it for a cache-only chunk drops both: the
 * caller still gets the new block entity, it is just never stored, ticked or rendered, and the chunk's map is not written.
 *
 * <h2>2. Block entities survive eviction without touching the map</h2>
 * {@code clearAllBlockEntities} makes four calls in order: {@code forEach(setRemoved)} (Collection.forEach ordinal 0),
 * {@code blockEntities.clear()} (Map.clear ordinal 0), then the two ticker calls (ordinal 1). Skipping only the two
 * ordinal-0 calls for a chunk the cache owns leaves the map untouched while the ticker half runs as vanilla. The
 * snapshot/restore path in {@link ChunkCacheManager} remains only as a fallback if these redirects fail to apply.
 */
@Mixin(LevelChunk.class)
public abstract class ChunkCacheLevelChunkMixin {

    @Inject(method = "addAndRegisterBlockEntity", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$noRegistrationInCachedChunks(BlockEntity blockEntity, CallbackInfo ci) {
        LevelChunk self = (LevelChunk) (Object) this;
        if (!ChunkCacheManager.isCacheOnly(self)) {
            return;
        }
        // The skipped method's first call, setBlockEntity, is what gives a new block entity its level, and the caller is
        // handed that object back, so set the level here; the chunk's map is still never written.
        if (blockEntity != null && !blockEntity.hasLevel()) {
            blockEntity.setLevel(self.getLevel());
        }
        ci.cancel();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @WrapOperation(method = "clearAllBlockEntities",
            at = @At(value = "INVOKE", target = "Ljava/util/Collection;forEach(Ljava/util/function/Consumer;)V", ordinal = 0),
            require = 0)
    private void killer560smod$keepBlockEntitiesUnremoved(Collection values, Consumer action,
            Operation<Void> original) {
        if (!ChunkCacheManager.keepsBlockEntities((LevelChunk) (Object) this, false)) {
            original.call(values, action);
        }
    }

    @SuppressWarnings("rawtypes")
    @WrapOperation(method = "clearAllBlockEntities",
            at = @At(value = "INVOKE", target = "Ljava/util/Map;clear()V", ordinal = 0),
            require = 0)
    private void killer560smod$keepBlockEntityMap(Map map,
            Operation<Void> original) {
        if (!ChunkCacheManager.keepsBlockEntities((LevelChunk) (Object) this, true)) {
            original.call(map);
        }
    }
}
