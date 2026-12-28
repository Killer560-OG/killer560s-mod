package com.killer560.hub.autosell;

import com.killer560.hub.util.PickupRoom;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.function.Predicate;

/** Room in the inventory, and what Auto Sell could make of it: the one check for anything that opens a sell menu by itself. */
public final class SellSpace {

    private SellSpace() {
    }

    /** Empty main and hotbar slots a picked up item can go in. */
    public static int free(Player player) {
        return PickupRoom.free(player);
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
