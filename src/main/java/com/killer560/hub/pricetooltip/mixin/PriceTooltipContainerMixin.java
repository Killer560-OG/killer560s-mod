package com.killer560.hub.pricetooltip.mixin;

import com.killer560.hub.pricetooltip.PriceTooltipFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/**
 * The container-slot half of the Price Tooltip (see {@link PriceTooltipScreenMixin}): {@code
 * AbstractContainerScreen#getTooltipFromContainerItem}, the funnel every chest-style menu's slot hover goes through.
 */
@Mixin(AbstractContainerScreen.class)
public abstract class PriceTooltipContainerMixin extends Screen {

    protected PriceTooltipContainerMixin(Component title) { super(title); }

    @ModifyReturnValue(method = "getTooltipFromContainerItem", at = @At("RETURN"), require = 0)
    private List<Component> killer560smod$appendPrices(List<Component> lines, ItemStack stack) {
        try {
            List<Component> out = PriceTooltipFeature.append(stack, lines);
            return out != null ? out : lines;
        } catch (Throwable ignored) {
            return lines; // visual only
        }
    }
}
