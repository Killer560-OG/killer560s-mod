package com.killer560.hub.privacy.mixin;

import com.killer560.hub.privacy.LookDither;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Fingerprint Scramble's look part: the mouse turn rounded to this session's fake sensitivity step (see LookDither). */
@Mixin(MouseHandler.class)
public abstract class FingerprintMouseMixin {

    @WrapOperation(method = "turnPlayer",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void killer560smod$ditherTurn(LocalPlayer player, double yaw, double pitch, Operation<Void> original) {
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && LookDither.on()) {
            original.call(player, LookDither.yaw(yaw), LookDither.pitch(pitch));
            return;
        }
        original.call(player, yaw, pitch);
    }
}
