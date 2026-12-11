package com.killer560.hub.itemcompare.mixin;

import com.killer560.hub.itemcompare.ItemCompareFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Adds the Item Compare section to client-built item tooltips. Draw-only: the item's data is untouched. */
@Mixin(value = Screen.class, priority = 2100)
public abstract class ItemCompareTooltipMixin {

    @ModifyReturnValue(
            method = "getTooltipFromItem(Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;",
            at = @At("RETURN"),
            require = 0
    )
    private static List<Component> killer560smod$itemCompare(List<Component> lines, Minecraft client, ItemStack stack) {
        try {
            return ItemCompareFeature.append(stack, lines);
        } catch (Throwable ignored) {
            return lines; // visual only
        }
    }
}
