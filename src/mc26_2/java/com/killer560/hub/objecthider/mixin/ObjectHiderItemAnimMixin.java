package com.killer560.hub.objecthider.mixin;

import com.killer560.hub.objecthider.ObjectHiderConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * "No eat animation" and "No shortbow swing" (both OFF by default, {@link ObjectHiderConfig}). 26.2 copy.
 *
 * <p>Eat cancels {@code applyEatTransform}. The swing hook is a single-parameter {@code @ModifyVariable} on the swing
 * progress {@code attack} of {@code submitArmWithItem} ({@code ordinal = 2}); it has no per-hand context, so it reads
 * the player's hands and zeroes the swing when either holds a shortbow (over-suppressing the off-hand swing when
 * dual-wielding is accepted).
 */
@Mixin(ItemInHandRenderer.class)
public abstract class ObjectHiderItemAnimMixin {

    @Inject(method = "applyEatTransform", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$objectHider$noEatAnimation(PoseStack poseStack, float partialTick, HumanoidArm arm,
                                                           ItemStack stack, Player player, CallbackInfo ci) {
        if (ObjectHiderConfig.getInstance().isNoEatAnimation()) {
            ci.cancel();
        }
    }

    @ModifyVariable(method = "submitArmWithItem", at = @At("HEAD"), ordinal = 2, argsOnly = true, require = 0)
    private float killer560smod$objectHider$noShortbowSwing(float attack) {
        if (!ObjectHiderConfig.getInstance().isNoShortbowSwing()) {
            return attack;
        }
        Player player = Minecraft.getInstance().player;
        if (player != null && (com.killer560.hub.trajectories.Shortbows.isShortbowId(player.getMainHandItem())
                || com.killer560.hub.trajectories.Shortbows.isShortbowId(player.getOffhandItem()))) {
            return 0f;
        }
        return attack;
    }
}
