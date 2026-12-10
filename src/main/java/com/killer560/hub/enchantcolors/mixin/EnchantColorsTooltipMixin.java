package com.killer560.hub.enchantcolors.mixin;

import com.killer560.hub.enchantcolors.EnchantColorsFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Recolors enchantment names in item lore (see {@link EnchantColorsFeature}). Injects on the RETURN of
 *  {@code Screen.getTooltipFromItem}, the one funnel every container, inventory and item tooltip passes through, so only what is
 *  drawn changes. {@code require = 0} so a signature change disables the feature instead of crashing; the body swallows throwables. */
@Mixin(Screen.class)
public abstract class EnchantColorsTooltipMixin {

    @ModifyReturnValue(
            method = "getTooltipFromItem(Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;",
            at = @At("RETURN"),
            require = 0
    )
    private static List<Component> killer560smod$colorEnchants(List<Component> lines, Minecraft client, ItemStack stack) {
        try {
            return EnchantColorsFeature.recolor(stack, lines);
        } catch (Throwable ignored) {
            return lines; // visual only
        }
    }
}
