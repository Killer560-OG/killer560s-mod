package com.killer560.hub.util.mixin;

import com.killer560.hub.util.SafePipeline;
import net.minecraft.client.renderer.ShaderManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells {@link SafePipeline} that vanilla is about to drop every compiled pipeline (a resource reload), so each of the
 * mod's own is compiled and checked again before its next draw. HEAD, not RETURN: 26.2 clears its cache before it can
 * throw. The first descriptor is 26.3's {@code apply}, the second 26.2's.
 */
@Mixin(ShaderManager.class)
public abstract class ShaderReloadMixin {

    @Inject(method = {
            "apply(Lcom/mojang/renderpearl/api/device/GpuDevice;Lnet/minecraft/client/renderer/ShaderManager$PendingResults;)V",
            "apply(Lnet/minecraft/client/renderer/ShaderManager$Configs;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V"},
            at = @At("HEAD"))
    private void killer560smod$shadersReloaded(CallbackInfo ci) {
        SafePipeline.shadersReloaded();
    }
}
