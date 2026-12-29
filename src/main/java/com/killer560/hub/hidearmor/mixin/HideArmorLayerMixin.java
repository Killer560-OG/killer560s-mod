package com.killer560.hub.hidearmor.mixin;

import com.killer560.hub.hidearmor.HideArmorConfig;
import com.llamalad7.mixinextras.injector.WrapWithCondition;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Skips one worn armor piece of a player (Hide Armor): a condition on each of submit's four renderArmorPiece calls. */
@Mixin(HumanoidArmorLayer.class)
public abstract class HideArmorLayerMixin {

    @WrapWithCondition(method = "submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/client/renderer/entity/state/HumanoidRenderState;FF)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/layers/HumanoidArmorLayer;renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/renderer/entity/state/HumanoidRenderState;)V"),
            require = 1)
    private boolean killer560smod$hideArmor(HumanoidArmorLayer<?, ?, ?> layer, PoseStack pose, SubmitNodeCollector collector,
            ItemStack stack, EquipmentSlot slot, int light, HumanoidRenderState state) {
        if (state instanceof AvatarRenderState avatar && HideArmorConfig.hides(avatar, slot)) {
            HideArmorConfig.rendersSkipped++;
            return false;
        }
        return true;
    }
}
