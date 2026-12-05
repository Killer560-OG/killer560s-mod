package com.killer560.hub.heldoutline.mixin;

import com.killer560.hub.heldoutline.HeldOutlineRenderer;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Held Item Outline hooks on {@code GameRenderer}, 26.3 copy:
 * <ul>
 * <li>{@code renderItemInHand} HEAD; {@code camera.viewRotationMatrix} is the hand view.</li>
 * <li>{@code render3dHud} just before {@code ScreenEffectRenderer.submit}, which follows {@code renderItemInHand}; the
 * hud projection is set by then.</li>
 * </ul>
 */
@Mixin(GameRenderer.class)
public abstract class HeldOutlineGameRendererMixin {

    @Inject(method = "renderItemInHand", at = @At("HEAD"), require = 0)
    private void killer560smod$heldOutlineBegin(CameraRenderState camera, PlayerRenderState player,
                                                GpuTextureView depth, CallbackInfo ci) {
        HeldOutlineRenderer.beginHands(camera.viewRotationMatrix);
    }

    @Inject(method = "render3dHud", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ScreenEffectRenderer;submit(FLnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/PlayerRenderState;Lnet/minecraft/client/renderer/state/level/CameraRenderState;Z)V"),
            require = 0)
    private void killer560smod$heldOutlineAfterHands(CallbackInfo ci) {
        HeldOutlineRenderer.afterHands();
    }
}
