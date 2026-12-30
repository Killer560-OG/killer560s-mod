package com.killer560.hub.leftclickew.mixin;

import com.killer560.hub.leftclickew.LeftClickEtherwarp;
import com.killer560.hub.pathfinding.MoveHooks;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Left Click Etherwarp's and Left Click Opens Secrets' hooks in {@code Minecraft}: handleKeybinds reads the attack clicks
 * ({@code startAttack}), then the use clicks, then {@code continueAttack} for a held button, all before the player's tick
 * sends this tick's input and movement packets.
 */
@Mixin(Minecraft.class)
public abstract class LeftClickEtherwarpMinecraftMixin {

    @Inject(method = "handleKeybinds", at = @At("HEAD"))
    private void killer560smod$leftClickEwPending(CallbackInfo ci) {
        com.killer560.hub.util.HandDigAim.owedSwing((Minecraft) (Object) this);
        LeftClickEtherwarp.beforeKeybinds((Minecraft) (Object) this);
    }

    @Inject(method = "handleKeybinds", at = @At("TAIL"))
    private void killer560smod$swingBehindUse(CallbackInfo ci) {
        com.killer560.hub.util.HandDigAim.swingBehindUse((Minecraft) (Object) this);
    }

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void killer560smod$leftClickEw(CallbackInfoReturnable<Boolean> cir) {
        // Left Click Opens Secrets first: a click on a secret is that secret's right click, whatever is held.
        if (MoveHooks.ap3.holdsHand()
                || MoveHooks.leftClickSecret.test((Minecraft) (Object) this)
                || LeftClickEtherwarp.onLeftClick((Minecraft) (Object) this)) {
            cir.setReturnValue(false);
            return;
        }
        if (!com.killer560.hub.util.HandDigAim.beforeAttack((Minecraft) (Object) this)) { // his dig or shot under a held camera
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "startAttack", at = @At("RETURN"))
    private void killer560smod$handDigSent(CallbackInfoReturnable<Boolean> cir) {
        com.killer560.hub.util.HandDigAim.afterDig();
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void killer560smod$leftClickEwHeld(boolean leftClick, CallbackInfo ci) {
        if (leftClick && MoveHooks.ap3.holdsHand() // AP3's held-back act has this tick
                || MoveHooks.leftClickSecretHeld.test((Minecraft) (Object) this, leftClick)
                || LeftClickEtherwarp.suppressHeldAttack((Minecraft) (Object) this, leftClick)) {
            ci.cancel();
            return;
        }
        if (leftClick && !com.killer560.hub.util.HandDigAim.beforeHeldDig((Minecraft) (Object) this)) {
            ci.cancel();
        }
    }

    /** His held or clicked right click waits while AP3's held-back act or an aura's block click has this tick. */
    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void killer560smod$ap3HoldsUse(CallbackInfo ci) {
        if (MoveHooks.ap3.holdsHand() || com.killer560.hub.util.ActionGate.holdsHisUse()) {
            ci.cancel();
            return;
        }
        // His block click rides this tick's move packet, or waits for it to have gone.
        if (com.killer560.hub.util.BeforeMove.holdHisUse((Minecraft) (Object) this)) ci.cancel();
    }

    @Inject(method = "startUseItem", at = @At("RETURN"))
    private void killer560smod$hisUseSent(CallbackInfo ci) {
        com.killer560.hub.util.BeforeMove.releaseHisUse();
    }

    @Inject(method = "continueAttack", at = @At("RETURN"))
    private void killer560smod$handDigHeldSent(boolean leftClick, CallbackInfo ci) {
        com.killer560.hub.util.HandDigAim.afterDig();
    }
}
