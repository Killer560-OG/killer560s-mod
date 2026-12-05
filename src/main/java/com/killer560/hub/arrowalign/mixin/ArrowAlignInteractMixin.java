package com.killer560.hub.arrowalign.mixin;

import com.killer560.hub.arrowalign.ArrowAlignFeature;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Prevent Misclicks + real-click tracking on {@code MultiPlayerGameMode#interact}; bails for anything but a tracked
 *  arrow frame. A blocked click returns {@code SUCCESS_SERVER}, not FAIL (FAIL/PASS fall through to {@code useItem}):
 *  no packet, swing or item use. */
@Mixin(MultiPlayerGameMode.class)
public abstract class ArrowAlignInteractMixin {

    @Inject(method = "interact(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/EntityHitResult;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$arrowAlignInteract(Player player, Entity entity, EntityHitResult hitResult,
                                                 InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        if (ArrowAlignFeature.onInteractAttempt(entity, player.isShiftKeyDown())) {
            cir.setReturnValue(InteractionResult.SUCCESS_SERVER);
        }
    }
}
