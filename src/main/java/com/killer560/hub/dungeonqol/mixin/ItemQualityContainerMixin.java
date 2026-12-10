package com.killer560.hub.dungeonqol.mixin;

import com.killer560.hub.dungeonqol.ItemQualityFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** The container-slot half of Item Quality (see {@link ItemQualityTooltipMixin}): a chest-style menu's slot hover builds its
 *  tooltip in {@code getTooltipFromContainerItem}, which does not pass through {@code Screen.getTooltipFromItem}. The line is never added twice. */
@Mixin(AbstractContainerScreen.class)
public abstract class ItemQualityContainerMixin extends Screen {

    protected ItemQualityContainerMixin(Component title) { super(title); }

    @ModifyReturnValue(method = "getTooltipFromContainerItem", at = @At("RETURN"), require = 0)
    private List<Component> killer560smod$itemQuality(List<Component> lines, ItemStack stack) {
        try {
            return ItemQualityFeature.addLine(stack, lines);
        } catch (Throwable ignored) {
            return lines; // visual only
        }
    }
}
