package com.killer560.hub.roomsim.mixin;

import com.killer560.hub.roomsim.SimState;

import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Removes the movement FOV change entirely while the sim is active (sprint included): {@code /speed} writes
 * {@code MOVEMENT_SPEED}, which vanilla's {@code getFieldOfViewModifier} widens into a permanent fisheye. Not done through
 * {@code fovEffectScale}, a saved option that would stay off for every world he plays afterward.
 */
@Mixin(AbstractClientPlayer.class)
public abstract class SimFovMixin {

    @Inject(method = "getFieldOfViewModifier", at = @At("HEAD"), cancellable = true)
    private void killer560smod$flatFovInTheSim(boolean useFovSetting, float partialTick,
                                               CallbackInfoReturnable<Float> cir) {
        if (SimState.isActive()) {
            cir.setReturnValue(1.0f);
        }
    }
}
