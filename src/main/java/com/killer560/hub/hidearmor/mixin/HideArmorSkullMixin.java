package com.killer560.hub.hidearmor.mixin;

import com.killer560.hub.hidearmor.HideArmorConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.CustomHeadLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.block.SkullBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A player skull worn as a helmet (a Skyblock skull helmet) counts as the Helmet slot. */
@Mixin(CustomHeadLayer.class)
public abstract class HideArmorSkullMixin {

    @Inject(method = "submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;FF)V",
            at = @At("HEAD"), cancellable = true, require = 1)
    private void killer560smod$hideSkull(PoseStack pose, SubmitNodeCollector collector, int light,
            LivingEntityRenderState state, float yRot, float xRot, CallbackInfo ci) {
        if (state.wornHeadType == SkullBlock.Types.PLAYER && state instanceof AvatarRenderState avatar
                && HideArmorConfig.hides(avatar, EquipmentSlot.HEAD)) {
            HideArmorConfig.rendersSkipped++;
            ci.cancel();
        }
    }
}
