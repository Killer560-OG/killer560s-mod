package com.killer560.hub.objecthider.mixin;

import com.killer560.hub.objecthider.ObjectHiderConfig;
import net.minecraft.world.item.ItemCooldowns;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** "Disable item cooldowns": zeroes the cooldown sweep only; {@code isOnCooldown} (real use gating) is untouched. */
@Mixin(ItemCooldowns.class)
public abstract class ObjectHiderCooldownMixin {

    @Inject(method = "getCooldownPercent", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$objectHider$cooldownPercent(CallbackInfoReturnable<Float> cir) {
        if (ObjectHiderConfig.getInstance().isDisableItemCooldowns()) {
            cir.setReturnValue(0.0F);
        }
    }
}
