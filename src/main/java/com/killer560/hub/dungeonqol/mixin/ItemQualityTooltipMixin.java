package com.killer560.hub.dungeonqol.mixin;

import com.killer560.hub.dungeonqol.ItemQualityFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Item Quality line on the same tooltip funnel Enchant Colors uses (see its mixin for why this method). */
@Mixin(Screen.class)
public abstract class ItemQualityTooltipMixin {

    @ModifyReturnValue(
            method = "getTooltipFromItem(Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;",
            at = @At("RETURN"),
            require = 0
    )
    private static List<Component> killer560smod$itemQuality(List<Component> lines, Minecraft client, ItemStack stack) {
        try {
            return ItemQualityFeature.addLine(stack, lines);
        } catch (Throwable ignored) {
            return lines; // visual only
        }
    }
}
