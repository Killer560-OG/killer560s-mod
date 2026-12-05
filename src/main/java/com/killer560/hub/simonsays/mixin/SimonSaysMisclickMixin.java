package com.killer560.hub.simonsays.mixin;

import com.killer560.hub.simonsays.SimonSaysFeature;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * "Prevent Misclicks": {@code MultiPlayerGameMode#useItemOn} is where every block right-click goes, including the
 * mod's own clicks. {@link SimonSaysFeature#shouldBlockClick} is true only for a position that is not the
 * current target, so the mod's own clicks are never blocked.
 * <p>
 * Also logs real click timing for the start button ({@link SimonSaysFeature#onRealBlockInteractAttempt}): polling
 * block state misses rapid repeat clicks on a still-powered button.
 * <p>
 * Called for every block interaction in the game, so both hooks bail out at once unless the position is one this
 * feature cares about.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class SimonSaysMisclickMixin {

    @Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
    private void killer560smod$blockMisclick(LocalPlayer player, InteractionHand hand, BlockHitResult hitResult,
                                              CallbackInfoReturnable<InteractionResult> cir) {
        SimonSaysFeature.onRealBlockInteractAttempt(hitResult.getBlockPos());
        if (SimonSaysFeature.shouldBlockClick(hitResult.getBlockPos(), player.isShiftKeyDown())) {
            cir.setReturnValue(InteractionResult.FAIL);
        }
    }
}
