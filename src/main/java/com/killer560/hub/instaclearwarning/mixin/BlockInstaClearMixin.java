package com.killer560.hub.instaclearwarning.mixin;

import com.killer560.hub.instaclearwarning.BlockInstaClear;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Block Insta Clear Doors: his own mouse clicks only. The automations click doors through {@code gameMode.useItemOn},
 * never through these three methods, so they are never held back. Nothing is sent when a click is cancelled.
 */
@Mixin(Minecraft.class)
public abstract class BlockInstaClearMixin {

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockInstaAttack(CallbackInfoReturnable<Boolean> cir) {
        if (BlockInstaClear.holds((Minecraft) (Object) this)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockInstaHeld(boolean leftClick, CallbackInfo ci) {
        if (leftClick && BlockInstaClear.holds((Minecraft) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockInstaUse(CallbackInfo ci) {
        if (BlockInstaClear.holds((Minecraft) (Object) this)) {
            ci.cancel();
        }
    }
}
