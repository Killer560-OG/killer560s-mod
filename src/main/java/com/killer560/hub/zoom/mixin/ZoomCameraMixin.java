package com.killer560.hub.zoom.mixin;

import com.killer560.hub.zoom.ZoomFeature;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Narrows the field of view Zoom asks for.
 *
 * <p>The hook is {@code Camera.calculateFov(F)F} (private). {@code Camera.update} stores its result in the {@code fov}
 * field and hands that field straight to {@code setupPerspective} and {@code createProjectionMatrixForCulling}.
 * {@code Camera.getFov()} only reads the field back and is NOT on the render path (a hook there does nothing), and
 * hooking only here avoids a double zoom. {@code calculateHudFov} (the hand) is left alone on purpose.
 */
@Mixin(Camera.class)
public abstract class ZoomCameraMixin {

    @Inject(method = "calculateFov(F)F", at = @At("RETURN"), cancellable = true, require = 0)
    private void killer560smod$zoomFov(float partialTicks, CallbackInfoReturnable<Float> cir) {
        // Panorama screenshots return a fixed 90 and must stay 90.
        if (((Camera) (Object) this).isPanoramicMode()) return;
        cir.setReturnValue(ZoomFeature.applyFov(cir.getReturnValue()));
    }
}
