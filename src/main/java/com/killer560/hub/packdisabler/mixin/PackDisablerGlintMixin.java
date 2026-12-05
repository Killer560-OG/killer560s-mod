package com.killer560.hub.packdisabler.mixin;

import com.killer560.hub.packdisabler.PackDisabler;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Pack Disabler's enchanted looks: {@code ItemStack.hasFoil} decides the glint; the first test is a cheap set lookup of the pack model. */
@Mixin(ItemStack.class)
public class PackDisablerGlintMixin {

    @ModifyReturnValue(method = "hasFoil", at = @At("RETURN"))
    private boolean killer560smod$packDisablerGlint(boolean foil) {
        return foil || PackDisabler.forcedGlint((ItemStack) (Object) this);
    }
}
