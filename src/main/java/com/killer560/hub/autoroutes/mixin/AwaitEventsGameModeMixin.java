package com.killer560.hub.autoroutes.mixin;

import com.killer560.hub.autoroutes.AwaitEvents;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * Auto Routes' await: our own right click on a block ({@code useItemOn}, where vanilla's and every block click in
 * this mod go). Read-only, at RETURN: a FAIL is a click refused client-side that sent no packet, so it is not counted.
 * Also {@code useItem} and {@code attack}: a use or hit of ours, which a crypt or prince kill is attributed to.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class AwaitEventsGameModeMixin {

    @Inject(method = "useItemOn", at = @At("RETURN"), require = 0)
    private void killer560smod$awaitBlockClick(LocalPlayer player, InteractionHand hand, BlockHitResult hit,
                                               CallbackInfoReturnable<InteractionResult> cir) {
        if (!com.killer560.hub.modules.Modules.installed("autoroutes")) {
            return;
        }
        try {
            if (cir.getReturnValue() != InteractionResult.FAIL && hit != null) {
                AwaitEvents.onLocalBlockClick(hit);
            } else if (hit != null) {
                if (!com.killer560.hub.util.SkyblockGate.inOtherGame()) {
                    com.killer560.hub.util.ModLog.get("killer560smod-autoroutes").info(
                            "[AwaitEvents] block click at {} refused client-side (FAIL) - no packet, not counted",
                            hit.getBlockPos() == null ? "?" : hit.getBlockPos().toShortString());
                }
                AwaitEvents.onLocalBlockClickRefused(hit); // not a secret: nothing was sent
            }
        } catch (RuntimeException ignored) {
            // never breaks a click
        }
    }

    @Inject(method = "useItem", at = @At("HEAD"), require = 0)
    private void killer560smod$awaitUse(Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        if (com.killer560.hub.modules.Modules.installed("autoroutes")) AwaitEvents.onLocalWeaponUse();
        // GrimAC DuplicateRotPlace: a repeating feature turn moves before the use_item carries it.
        if (player instanceof LocalPlayer lp) com.killer560.hub.util.PlaceRotationGuard.beforeUse(lp);
    }

    @Inject(method = "attack", at = @At("HEAD"), require = 0)
    private void killer560smod$awaitAttack(Player player, Entity target, CallbackInfo ci) {
        if (com.killer560.hub.modules.Modules.installed("autoroutes")) AwaitEvents.onLocalWeaponUse();
    }
}
