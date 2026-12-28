package com.killer560.hub.autosell;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.function.Predicate;

/** Room in the inventory, and what Auto Sell could make of it: the one check for anything that opens a sell menu by itself. */
public final class SellSpace {

    /** The SkyBlock Menu's slot (the map's in a run): nothing picked up goes there. */
    private static final int MENU_SLOT = 8;

    private SellSpace() {
    }

    /** Empty main and hotbar slots a picked up item can go in. */
    public static int free(Player player) {
        return count(player, ItemStack::isEmpty) - (player.getInventory().getItem(MENU_SLOT).isEmpty() ? 1 : 0);
    }

    /** Stacks on him that Auto Sell would sell ({@link AutoSellFeature#isSellListed}: his lists, never an Item Protect item). */
    public static int listed(Player player) {
        return count(player, AutoSellFeature::isSellListed);
    }

    private static int count(Player player, Predicate<ItemStack> test) {
        int n = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            if (test.test(player.getInventory().getItem(i))) {
                n++;
            }
        }
        return n;
    }
}
