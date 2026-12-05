package com.killer560.hub.objecthider.mixin;

import com.killer560.hub.objecthider.ObjectHiderConfig;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * "Hide" dropdown (Health / Absorption / Mount health / Regeneration bounce / Armor / Hunger), all six OFF by default -
 * {@link ObjectHiderConfig}. {@code Hud} only EXTRACTS a render state, so canceling the extract call draws nothing for
 * that bar; purely visual, no values or packets change.
 *
 * <p>Absorption and the regen bounce are read inline in {@code extractPlayerHealth} (too broad to cancel), which calls
 * {@code getAbsorptionAmount()} and {@code hasEffect(Holder)} once each, so each is modified at its one call.
 *
 * <p>One copy per Minecraft version (a {@code @Mixin} target cannot come from the compat facade); a change to one
 * belongs in the other, since {@code defaultRequire: 0} makes a stale copy fail silently.
 */
@Mixin(Hud.class)
public abstract class ObjectHiderGuiMixin {

    @Inject(method = "extractHearts", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$objectHider$extractHearts(CallbackInfo ci) {
        if (ObjectHiderConfig.getInstance().isHideHealthBar()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractArmor", at = @At("HEAD"), cancellable = true, require = 0)
    private static void killer560smod$objectHider$extractArmor(CallbackInfo ci) {
        if (ObjectHiderConfig.getInstance().isHideArmorBar()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractFood", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$objectHider$extractFood(CallbackInfo ci) {
        if (ObjectHiderConfig.getInstance().isHideHungerBar()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractVehicleHealth", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$objectHider$extractVehicleHealth(CallbackInfo ci) {
        if (ObjectHiderConfig.getInstance().isHideMountHealthBar()) {
            ci.cancel();
        }
    }

    @ModifyExpressionValue(method = "extractPlayerHealth",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getAbsorptionAmount()F"),
            require = 0)
    private float killer560smod$objectHider$absorption(float absorption) {
        return ObjectHiderConfig.getInstance().isHideAbsorptionHearts() ? 0.0F : absorption;
    }

    @ModifyExpressionValue(method = "extractPlayerHealth",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;hasEffect(Lnet/minecraft/core/Holder;)Z"),
            require = 0)
    private boolean killer560smod$objectHider$regenBounce(boolean hasEffect) {
        if (ObjectHiderConfig.getInstance().isHideRegenBounce()) {
            return false;
        }
        return hasEffect;
    }
}
