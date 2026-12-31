package com.killer560.hub.puzzlesolvers.mixin;

import com.killer560.hub.puzzlesolvers.TicTacToeSolverFeature;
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
 * Tic Tac Toe "Prevent Misclicks". Same hook as {@code SimonSaysMisclickMixin}: failing {@code MultiPlayerGameMode#useItemOn} at HEAD sends nothing.
 * {@link TicTacToeSolverFeature#shouldBlockClick} decides; a click let through goes to {@link TicTacToeSolverFeature#onUseBlock}.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class TicTacToeMisclickMixin {

    @Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
    private void killer560smod$tttBlockMisclick(LocalPlayer player, InteractionHand hand, BlockHitResult hitResult,
                                                CallbackInfoReturnable<InteractionResult> cir) {
        if (TicTacToeSolverFeature.shouldBlockClick(hitResult.getBlockPos(), player.isShiftKeyDown())) {
            cir.setReturnValue(InteractionResult.FAIL);
        } else {
            TicTacToeSolverFeature.onUseBlock(hitResult.getBlockPos());
        }
    }
}
