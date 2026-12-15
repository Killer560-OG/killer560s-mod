package com.killer560.hub.util.mixin;

import com.killer560.hub.util.StreamSafeOverlay;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The world is drawn with the camera's projection times the hurt tilt and view bob, then nausea on the same object. The
 * camera render state has neither, so Stream Safe keeps this frame's matrix. Same call on 26.2 and 26.3 (javap).
 */
@Mixin(GameRenderer.class)
public abstract class StreamSafeProjectionMixin {

    @ModifyExpressionValue(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lorg/joml/Matrix4f;mul(Lorg/joml/Matrix4fc;)Lorg/joml/Matrix4f;"))
    private Matrix4f killer560smod$worldProjection(Matrix4f projection) {
        StreamSafeOverlay.worldProjection = projection;
        return projection;
    }
}
