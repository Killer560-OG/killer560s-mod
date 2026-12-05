package com.killer560.hub.roomsim.mixin;

import com.killer560.hub.roomsim.SimAbilities;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * On Hypixel a right click on stone with an ability item PASSes on the client, so {@code startUseItem} sends the block
 * click and then the use in the same tick, and the server pairs them. The sim's hook claims such a click (SUCCESS), which
 * ended {@code startUseItem} after the block half and left util/RightClick holding it unpaired. When the hook claimed
 * the click this returns PASS so the use half goes out as on Hypixel. Only vanilla's own right click.
 */
@Mixin(Minecraft.class)
public abstract class SimUseHalfMixin {

    @WrapOperation(method = "startUseItem", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/"
            + "MultiPlayerGameMode;useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;"
            + "Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult killer560smod$simUseHalf(MultiPlayerGameMode gameMode, LocalPlayer player, InteractionHand hand,
                                                       BlockHitResult hit, Operation<InteractionResult> original) {
        int before = SimAbilities.blockClicksClaimed();
        InteractionResult result = original.call(gameMode, player, hand, hit);
        return SimAbilities.blockClicksClaimed() != before && result instanceof InteractionResult.Success
                ? InteractionResult.PASS : result;
    }
}
