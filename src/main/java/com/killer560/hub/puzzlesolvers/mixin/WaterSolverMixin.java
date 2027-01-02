package com.killer560.hub.puzzlesolvers.mixin;

import com.killer560.hub.puzzlesolvers.WaterSolverFeature;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Injects at the TAIL of the vanilla block-interact method, after the packet is sent: only records which lever time has been consumed, and only for a click whose result was {@code SUCCESS} (a non-SUCCESS result is a miss or a Hypixel off-hand double-fire). See {@link WaterSolverFeature}. */
@Mixin(MultiPlayerGameMode.class)
public abstract class WaterSolverMixin {

    @Inject(method = "useItemOn", at = @At("TAIL"))
    private void killer560smod$onUseItemOn(LocalPlayer player, InteractionHand hand, BlockHitResult hitResult,
                                            CallbackInfoReturnable<InteractionResult> cir) {
        // Crouched with a teleport item or blade, Hypixel's lever takes the click though vanilla here answers PASS.
        boolean crouched = hand == InteractionHand.MAIN_HAND && player.isShiftKeyDown() && !player.getMainHandItem().isEmpty()
                && com.killer560.hub.util.ItemNbt.takesCrouchedClick(player.getMainHandItem());
        if (cir.getReturnValue() == InteractionResult.SUCCESS || crouched) {
            WaterSolverFeature.onLeverClick(hitResult.getBlockPos());
        } else {
            try {
                WaterSolverFeature.onLeverClickNotCounted(hitResult.getBlockPos(), String.valueOf(cir.getReturnValue()));
            } catch (RuntimeException ignored) {
                // logging only - never let it break the click
            }
        }
    }
}
