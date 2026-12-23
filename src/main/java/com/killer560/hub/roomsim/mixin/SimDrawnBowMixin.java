package com.killer560.hub.roomsim.mixin;

import com.killer560.hub.roomsim.SimTerminator;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/**
 * The sim's Last Breath: vanilla draws it and times the release. It needs no arrows in the inventory (Hypixel's come from
 * the quiver), and it lets go the sim's own arrow, so it neither wears out nor leaves arrows to pick up.
 */
@Mixin(BowItem.class)
public abstract class SimDrawnBowMixin {

    @WrapOperation(method = {"use", "releaseUsing"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/"
            + "Player;getProjectile(Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack killer560smod$simQuiver(Player player, ItemStack bow, Operation<ItemStack> original) {
        return SimTerminator.isDrawnBow(player, bow) ? new ItemStack(Items.ARROW) : original.call(player, bow);
    }

    @WrapOperation(method = "releaseUsing", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/BowItem;shoot("
            + "Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;"
            + "Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/item/ItemStack;Ljava/util/List;FFZ"
            + "Lnet/minecraft/world/entity/LivingEntity;)V"))
    private void killer560smod$simArrow(BowItem item, ServerLevel level, LivingEntity shooter, InteractionHand hand,
                                        ItemStack bow, List<ItemStack> ammo, float velocity, float inaccuracy, boolean crit,
                                        LivingEntity target, Operation<Void> original) {
        if (shooter instanceof ServerPlayer sp && SimTerminator.isDrawnBow(sp, bow)) {
            SimTerminator.releaseDrawn(level, sp, velocity, inaccuracy);
        } else {
            original.call(item, level, shooter, hand, bow, ammo, velocity, inaccuracy, crit, target);
        }
    }
}
