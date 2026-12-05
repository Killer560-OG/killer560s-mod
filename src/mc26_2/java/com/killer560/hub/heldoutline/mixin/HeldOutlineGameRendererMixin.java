package com.killer560.hub.heldoutline.mixin;

import com.killer560.hub.heldoutline.HeldOutlineRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Held Item Outline hooks on {@code GameRenderer}, 26.2 copy:
 * <ul>
 * <li>{@code renderItemInHand} HEAD; the {@code Matrix4fc} is the hand view.</li>
 * <li>{@code renderLevel} just before {@code ScreenEffectRenderer.submit}, which follows {@code renderItemInHand}.</li>
 * </ul>
 */
@Mixin(GameRenderer.class)
public abstract class HeldOutlineGameRendererMixin {

    @Inject(method = "renderItemInHand", at = @At("HEAD"), require = 0)
    private void killer560smod$heldOutlineBegin(CameraRenderState camera, float partialTick, Matrix4fc view,
                                                CallbackInfo ci) {
        HeldOutlineRenderer.beginHands(view);
    }

    @Inject(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ScreenEffectRenderer;submit(ZZFLnet/minecraft/client/renderer/SubmitNodeCollector;Z)V"),
            require = 0)
    private void killer560smod$heldOutlineAfterHands262(DeltaTracker deltaTracker, CallbackInfo ci) {
        HeldOutlineRenderer.afterHands();
    }
}
