package com.killer560.hub.freecam.mixin;

import com.killer560.hub.freecam.FreecamFeature;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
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

    /**
     * Face-to-face section culling needs compiled sections all the way from the camera, which the chunks the server
     * never sent (and a camera inside a block) cannot give: off while Freecam flies, the frustum still culls.
     */
    @WrapOperation(method = "extractRenderState",
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/Minecraft;smartCull:Z"), require = 0)
    private boolean killer560smod$freecamNoSmartCull(Minecraft mc, Operation<Boolean> original) {
        return original.call(mc) && !FreecamFeature.isActive();
    }
}
