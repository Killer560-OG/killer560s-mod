package com.killer560.hub.enchantcolors.mixin;

import com.killer560.hub.enchantcolors.EnchantColorsFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Recolors enchantment names in item lore (see {@link EnchantColorsFeature}). Injects on the RETURN of
 *  {@code Screen.getTooltipFromItem}, the one funnel every container, inventory and item tooltip passes through, so only what is
 *  drawn changes. {@code require = 0} so a signature change disables the feature instead of crashing; the body swallows throwables. */
@Mixin(Screen.class)
public abstract class EnchantColorsTooltipMixin {

    @Inject(
            method = "getTooltipFromItem(Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;",
            at = @At("RETURN"),
            cancellable = true,
            require = 0
    )
    private static void killer560smod$colorEnchants(Minecraft client, ItemStack stack,
                                                    CallbackInfoReturnable<java.util.List<Component>> cir) {
        try {
            java.util.List<Component> lines = cir.getReturnValue();
            java.util.List<Component> recolored = EnchantColorsFeature.recolor(stack, lines);
            if (recolored != lines) {
                cir.setReturnValue(recolored);
            }
        } catch (Throwable ignored) {
            // Visual-only; the unmodified vanilla tooltip is already the return value.
        }
    }
}
