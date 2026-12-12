package com.killer560.hub.qolvisuals.mixin;

import com.killer560.hub.qolvisuals.QolVisuals;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No Damage Tilt: skips the camera shake vanilla applies after a hit. */
@Mixin(GameRenderer.class)
public abstract class QolHurtTiltMixin {

    @Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$qolvisuals$tilt(CallbackInfo ci) {
        if (QolVisuals.noDamageTilt()) {
            ci.cancel();
        }
    }
}
