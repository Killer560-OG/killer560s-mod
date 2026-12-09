package com.killer560.hub.freecam.mixin;

import com.killer560.hub.freecam.FreecamFeature;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Freecam: after {@code private void alignWithEntity(float)} (same on 26.2 and 26.3, javap) put the camera at the
 * Freecam position and look and mark it detached, so the player's own model is drawn. Only the camera is touched.
 */
@Mixin(Camera.class)
public abstract class FreecamCameraMixin {

    @Shadow
    private boolean detached;

    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Shadow
    protected abstract void setRotation(float yaw, float pitch);

    @Inject(method = "alignWithEntity", at = @At("TAIL"))
    private void killer560smod$freecam(float partialTick, CallbackInfo ci) {
        if (FreecamFeature.isActive()) {
            setPosition(FreecamFeature.pos(0, partialTick), FreecamFeature.pos(1, partialTick), FreecamFeature.pos(2, partialTick));
            setRotation(FreecamFeature.yaw(), FreecamFeature.pitch());
            detached = true;
        }
    }
}
