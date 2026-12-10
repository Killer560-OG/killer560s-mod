package com.killer560.hub.pricetooltip.mixin;

import com.killer560.hub.pricetooltip.PriceTooltipFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/**
 * Price Tooltip lines (see PriceTooltipFeature) on tooltips built through Screen#getTooltipFromItem; container slot hovers
 * are hooked by PriceTooltipContainerMixin, and the feature never adds its lines twice.
 */
@Mixin(Screen.class)
public abstract class PriceTooltipScreenMixin {

    @ModifyReturnValue(
            method = "getTooltipFromItem(Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;",
            at = @At("RETURN"),
            require = 0
    )
    private static List<Component> killer560smod$appendPrices(List<Component> lines, Minecraft client, ItemStack stack) {
        try {
            List<Component> out = PriceTooltipFeature.append(stack, lines);
            return out != null ? out : lines;
        } catch (Throwable ignored) {
            return lines; // visual only
        }
    }
}
