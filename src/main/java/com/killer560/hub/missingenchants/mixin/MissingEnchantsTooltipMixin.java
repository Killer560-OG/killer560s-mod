package com.killer560.hub.missingenchants.mixin;

import com.killer560.hub.missingenchants.MissingEnchantsFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Adds the Missing Enchants section to every client-built item tooltip (the same funnel Enchant Colors uses; the higher priority makes this run after its recolor). Draw-only: the item's data is untouched. */
@Mixin(value = Screen.class, priority = 2000)
public abstract class MissingEnchantsTooltipMixin {

    @ModifyReturnValue(
            method = "getTooltipFromItem(Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;",
            at = @At("RETURN"),
            require = 0
    )
    private static List<Component> killer560smod$missingEnchants(List<Component> lines, Minecraft client, ItemStack stack) {
        try {
            return MissingEnchantsFeature.append(stack, lines);
        } catch (Throwable ignored) {
            return lines; // visual only
        }
    }
}
