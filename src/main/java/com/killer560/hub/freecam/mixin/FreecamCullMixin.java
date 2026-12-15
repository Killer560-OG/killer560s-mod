package com.killer560.hub.freecam.mixin;

import com.killer560.hub.freecam.FreecamFeature;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Freecam: the visible-section search starts at the camera and stops at a section whose chunk is not loaded
 * ({@code runUpdates}, first {@code loadedChunks.contains}; same on 26.2 and 26.3, javap). The server loads chunks
 * around the player only, so a camera flown past them found nothing and the whole world vanished. While Freecam is on
 * the search passes through such chunks and reaches the loaded ones.
 */
@Mixin(SectionOcclusionGraph.class)
public abstract class FreecamCullMixin {

    @WrapOperation(method = "runUpdates",
            at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;contains(J)Z", ordinal = 0),
            require = 0)
    private boolean killer560smod$freecamThroughUnloaded(LongOpenHashSet loadedChunks, long chunk, Operation<Boolean> original) {
        return original.call(loadedChunks, chunk) || FreecamFeature.isActive();
    }
}
