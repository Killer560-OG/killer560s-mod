package com.killer560.hub.supporters.mixin;

import com.killer560.hub.supporters.CosmeticsStateMarker;
import com.killer560.hub.supporters.SupportersConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Width/Height/Thickness cosmetics. {@code state.scale} is one uniform float, so a separate non-uniform
 * {@code poseStack.scale(w, h, t)} at the TAIL of {@code AvatarRenderer.scale} is the only way to stretch one axis.
 * <p>
 * Local player only: {@code scale(...)} gets no entity, so {@link CosmeticsStateMarker} tags the state at
 * {@code extractRenderState}. Never shared and never touches hitbox or reach (a pose-stack scale only).
 * {@code require = 0}: a wrong target leaves the sliders inert.
 */
@Mixin(AvatarRenderer.class)
public abstract class CosmeticsModelShapeMixin {

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;"
            + "Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
            at = @At("TAIL"), require = 0)
    private void killer560smod$tagLocalPlayer(Avatar entity, AvatarRenderState state, float partialTick,
                                              CallbackInfo ci) {
        if (state instanceof CosmeticsStateMarker marker) {
            marker.killer560smod$setLocalPlayer(entity != null && entity == Minecraft.getInstance().player);
        }
    }

    @Inject(method = "scale(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;"
            + "Lcom/mojang/blaze3d/vertex/PoseStack;)V", at = @At("TAIL"), require = 0)
    private void killer560smod$applyShape(AvatarRenderState state, PoseStack poseStack, CallbackInfo ci) {
        if (!(state instanceof CosmeticsStateMarker marker) || !marker.killer560smod$isLocalPlayer()) return;
        SupportersConfig cfg = SupportersConfig.getInstance();
        float width = cfg.getModelWidth();
        float height = cfg.getModelHeight();
        float thickness = cfg.getModelThickness();
        if (width != 1.0f || height != 1.0f || thickness != 1.0f) {
            poseStack.scale(width, height, thickness);
        }
    }
}
