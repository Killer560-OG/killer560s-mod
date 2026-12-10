package com.killer560.hub.islands.mixin;

import com.killer560.hub.islands.HarpHelperFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Melody's Harp Helper's Hide Tooltips: an empty tooltip for every item while the harp menu is open. Same funnel as the
 *  other tooltip mixins ({@code Screen.getTooltipFromItem}); the check is one field read outside the harp. */
@Mixin(value = Screen.class, priority = 3000) // after every mixin that adds lines
public abstract class HarpTooltipMixin {

    @ModifyReturnValue(
            method = "getTooltipFromItem(Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;",
            at = @At("RETURN"),
            require = 0
    )
    private static List<Component> killer560smod$hideHarpTooltip(List<Component> lines, Minecraft client, ItemStack stack) {
        return HarpHelperFeature.hidesTooltips() ? List.of() : lines;
    }
}
