package com.killer560.hub.qolvisuals.mixin;

import com.killer560.hub.qolvisuals.QolVisuals;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * No Underwater Tint and See Out Of Blocks: cancel the two full-screen overlay draws. Both targets are private static
 * and their arguments differ between 26.2 and 26.3, so the handlers take only the callback (fire and the totem
 * animation are other methods and stay untouched).
 */
@Mixin(ScreenEffectRenderer.class)
public abstract class QolScreenOverlayMixin {

    @Inject(method = "submitWater", at = @At("HEAD"), cancellable = true, require = 0)
    private static void killer560smod$qolvisuals$water(CallbackInfo ci) {
        if (QolVisuals.noUnderwaterTint()) {
            ci.cancel();
        }
    }

    @Inject(method = "submitBlockSprite", at = @At("HEAD"), cancellable = true, require = 0)
    private static void killer560smod$qolvisuals$wall(CallbackInfo ci) {
        if (QolVisuals.seeOutOfBlocks()) {
            ci.cancel();
        }
    }
}
