package com.killer560.hub.helditem.mixin;

import com.killer560.hub.helditem.HeldItemConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Held Item Transform hooks on the first-person hand renderer - see {@link HeldItemConfig}. 26.2 copy.
 *  <p>{@code submitArmWithItem}: offset right after its {@code pushPose()}, rotation+scale before each {@code renderItem}
 *  submit (two call sites, only one runs per call), swing progress via {@code attack}. {@code submitHandsWithItems}: the
 *  two {@code Axis.rotationDegrees} view-bob sway rotations. Equip is in {@link HeldItemEquipMixin}.
 */
@Mixin(ItemInHandRenderer.class)
public abstract class HeldItemInHandRendererMixin {

    @Inject(method = "submitArmWithItem",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;pushPose()V", shift = At.Shift.AFTER),
            require = 0)
    private void killer560smod$heldItemOffset(AbstractClientPlayer player, float frameInterp, float xRot,
                                              InteractionHand hand, float attack, ItemStack itemStack,
                                              float inverseArmHeight, PoseStack poseStack,
                                              SubmitNodeCollector submitNodeCollector, int lightCoords,
                                              CallbackInfo ci) {
        if (!HeldItemConfig.isActive()) return;
        if (itemStack.isEmpty()) return;
        HeldItemConfig.HandTransform t = HeldItemConfig.getInstance().forHand(hand == InteractionHand.MAIN_HAND);
        if (t.x == 0f && t.y == 0f && t.z == 0f) return;
        float sign = killer560smod$armSign(player, hand);
        poseStack.translate(t.x * sign, t.y, t.z);
    }

    @Inject(method = "submitArmWithItem",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V"),
            require = 0)
    private void killer560smod$heldItemRotateScale(AbstractClientPlayer player, float frameInterp, float xRot,
                                                   InteractionHand hand, float attack, ItemStack itemStack,
                                                   float inverseArmHeight, PoseStack poseStack,
                                                   SubmitNodeCollector submitNodeCollector, int lightCoords,
                                                   CallbackInfo ci) {
        if (!HeldItemConfig.isActive()) return;
        HeldItemConfig.HandTransform t = HeldItemConfig.getInstance().forHand(hand == InteractionHand.MAIN_HAND);
        float sign = killer560smod$armSign(player, hand);
        if (t.rotX != 0f) com.killer560.hub.compat.McRender.rotate(poseStack, Axis.XP.rotationDegrees(t.rotX));
        if (t.rotY != 0f) com.killer560.hub.compat.McRender.rotate(poseStack, Axis.YP.rotationDegrees(t.rotY * sign));
        if (t.rotZ != 0f) com.killer560.hub.compat.McRender.rotate(poseStack, Axis.ZP.rotationDegrees(t.rotZ * sign));
        if (t.scale != 1.0f) poseStack.scale(t.scale, t.scale, t.scale);
    }

    /** {@code attack} is the swing progress (0 = at rest); pinning it to 0 removes the swing arc/rotation. */
    @ModifyVariable(method = "submitArmWithItem", at = @At("HEAD"), ordinal = 2, argsOnly = true, require = 0)
    private float killer560smod$heldItemNoSwing(float attack) {
        if (!HeldItemConfig.isActive()) return attack;
        return HeldItemConfig.getInstance().isNoSwing() ? 0f : attack;
    }

    /** The two {@code Axis.rotationDegrees} calls in submitHandsWithItems are the look-around sway; zeroing their angle keeps the item still. */
    @ModifyArg(method = "submitHandsWithItems",
            at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotationDegrees(F)Lorg/joml/Quaternionf;"),
            index = 0, require = 0)
    private float killer560smod$heldItemNoSway(float degrees) {
        if (!HeldItemConfig.isActive()) return degrees;
        return HeldItemConfig.getInstance().isNoHandSway() ? 0f : degrees;
    }

    /** Swing Range: {@code swingArm} makes exactly one {@code PoseStack.translate}, the item's travel on a hit; the setting scales it. */
    @WrapOperation(method = "swingArm",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V"),
            require = 0)
    private void killer560smod$swingRange(PoseStack poseStack, float x, float y, float z, Operation<Void> original) {
        float r = HeldItemConfig.isActive() ? HeldItemConfig.getInstance().getSwingRange() : 1f;
        if (r != 1f) {
            HeldItemConfig.swingRangeApplied++;
        }
        original.call(poseStack, x * r, y * r, z * r);
    }

    private static float killer560smod$armSign(AbstractClientPlayer player, InteractionHand hand) {
        HumanoidArm arm = hand == InteractionHand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
        return arm == HumanoidArm.RIGHT ? 1f : -1f;
    }
}
