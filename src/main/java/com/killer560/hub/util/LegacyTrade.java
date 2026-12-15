package com.killer560.hub.util;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

/**
 * Items Hypixel only takes back in the Legacy Trades menu: their lore ends "... no longer supported, and can be exchanged
 * in your Legacy Trades menu, accessed through /legacytrades." (wrapped over several lines, so only the command is
 * matched). /reclaim refuses them, the Bazaar no longer trades them and they are worth no coins.
 */
public final class LegacyTrade {

    public static final String COMMAND = "/legacytrades";

    private LegacyTrade() {
    }

    /** Scans the lore: callers on a render path cache the answer per stack. */
    public static boolean is(ItemStack stack) {
        ItemLore lore = stack == null || stack.isEmpty() ? null : stack.get(DataComponents.LORE);
        if (lore != null) {
            for (Component line : lore.lines()) {
                if (ChatFormatting.stripFormatting(line.getString()).contains(COMMAND)) {
                    return true;
                }
            }
        }
        return false;
    }
}
