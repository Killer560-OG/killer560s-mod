package com.killer560.hub.puzzlesolvers.mixin;

import com.killer560.hub.puzzlesolvers.BoulderSolverFeature;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Injects at the TAIL of the vanilla block-interact method, after the packet is sent: only removes a solved position from {@link BoulderSolverFeature}'s list. */
@Mixin(MultiPlayerGameMode.class)
public abstract class BoulderSolverMixin {

    @Inject(method = "useItemOn", at = @At("TAIL"))
    private void killer560smod$onUseItemOn(LocalPlayer player, InteractionHand hand, BlockHitResult hitResult,
                                            CallbackInfoReturnable<InteractionResult> cir) {
        BoulderSolverFeature.onPlayerInteract(hitResult.getBlockPos());
    }
}
