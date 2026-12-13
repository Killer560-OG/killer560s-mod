package com.killer560.hub.freecam.mixin;

import com.killer560.hub.freecam.FreecamFeature;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Freecam: the mouse turns the camera and never the player (the same call Freelook's pan wraps, javap 26.2 and 26.3). */
@Mixin(MouseHandler.class)
public abstract class FreecamMouseMixin {

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$freecamScroll(long window, double xOffset, double yOffset, CallbackInfo ci) {
        if (window == Minecraft.getInstance().getWindow().handle() && FreecamFeature.onScroll(yOffset)) {
            ci.cancel();
        }
    }

    @WrapOperation(method = "turnPlayer",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void killer560smod$freecamTurn(LocalPlayer player, double yaw, double pitch, Operation<Void> original) {
        if (FreecamFeature.isActive()) {
            FreecamFeature.turn(yaw, pitch);
            return;
        }
        original.call(player, yaw, pitch);
    }
}
