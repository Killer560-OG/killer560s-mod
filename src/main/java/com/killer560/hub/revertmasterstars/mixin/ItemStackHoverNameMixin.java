package com.killer560.hub.revertmasterstars.mixin;

import com.killer560.hub.revertmasterstars.RevertMasterStarsFeature;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Swaps the return value of {@code ItemStack#getHoverName()}; display text only. */
@Mixin(ItemStack.class)
public abstract class ItemStackHoverNameMixin {

    @Inject(method = "getHoverName", at = @At("RETURN"), cancellable = true)
    private void killer560smod$revertMasterStars(CallbackInfoReturnable<Component> cir) {
        Component original = cir.getReturnValue();
        Component modified = RevertMasterStarsFeature.modifyHoverName(original);
        if (modified != original) {
            cir.setReturnValue(modified);
        }
    }
}
