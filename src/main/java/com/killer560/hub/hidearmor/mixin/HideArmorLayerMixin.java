package com.killer560.hub.hidearmor.mixin;

import com.killer560.hub.hidearmor.HideArmorConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Skips one worn armor piece of a player (Hide Armor). */
@Mixin(HumanoidArmorLayer.class)
public abstract class HideArmorLayerMixin {

    @Inject(method = "renderArmorPiece", at = @At("HEAD"), cancellable = true, require = 1)
    private void killer560smod$hideArmor(PoseStack pose, SubmitNodeCollector collector, ItemStack stack,
            EquipmentSlot slot, int light, HumanoidRenderState state, CallbackInfo ci) {
        if (state instanceof AvatarRenderState avatar && HideArmorConfig.hides(avatar, slot)) {
            HideArmorConfig.rendersSkipped++;
            ci.cancel();
        }
    }
}
