package com.killer560.hub.armourdye.mixin;

import com.killer560.hub.armourdye.ArmourDye;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.DyedItemColor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Overrides {@code DyedItemColor.getOrDefault}, which both render paths ask for the leather tint, so one hook covers
 *  every surface and never adds a {@code minecraft:dyed_color} component. */
@Mixin(DyedItemColor.class)
public class ArmourDyeColorMixin {

    @Inject(method = "getOrDefault(Lnet/minecraft/world/item/ItemStack;I)I", at = @At("RETURN"), cancellable = true)
    private static void killer560smod$armourDyeColor(ItemStack stack, int fallback, CallbackInfoReturnable<Integer> cir) {
        // One volatile read when the feature is off (the default).
        if (!ArmourDye.active()) {
            return;
        }
        int original = cir.getReturnValueI();
        // ArmourDye swallows its own exceptions, so a bad entry never throws out of a render call.
        int replaced = ArmourDye.dyeColor(stack, original);
        if (replaced != original) {
            cir.setReturnValue(replaced);
        }
    }
}
