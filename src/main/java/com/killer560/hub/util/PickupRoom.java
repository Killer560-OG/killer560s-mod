package com.killer560.hub.util;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

/** Whether what lies on the floor can still go into his inventory. */
public final class PickupRoom {

    /** The SkyBlock Menu's slot (the map's in a run): nothing picked up goes there. */
    private static final int MENU_SLOT = 8;
    /** Ticks a wait gives an item that lies where he takes it: nearly all his on Hypixel came within 8. */
    private static final int TAKE_TICKS = 10;

    private PickupRoom() {
    }

    /** Empty main and hotbar slots a picked up item can go in. */
    public static int free(Player player) {
        int n = player.getInventory().getItem(MENU_SLOT).isEmpty() ? -1 : 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            if (player.getInventory().getItem(i).isEmpty()) {
                n++;
            }
        }
        return n;
    }

    /** Vanilla's pickup box round his body (the server takes an item it touches), a quarter block wider to be safe. */
    public static AABB reach(Player player) {
        return player.getBoundingBox().inflate(1.25, 0.75, 1.25);
    }

    /** Whether {@code item} lies where the Magnetic Talisman takes items from: 3 times vanilla's box round his {@code body}. */
    public static boolean inMagnet(AABB body, AABB item) {
        return item.intersects(body.inflate(3.0, 1.5, 3.0));
    }

    /** Whether the Magnetic Talisman may still take an item in its box {@code waited} ticks into a wait. Without the
     *  talisman, or with no room left, an item past {@link #reach} lies there for good. */
    public static boolean magnetMayTake(long waited) {
        return waited < TAKE_TICKS;
    }

    /** {@code e} has lain where he or his magnet takes it for {@code waited} ticks and has nowhere to go on him: it will not be picked up. */
    public static boolean cannotTake(Player player, ItemEntity e, long waited) {
        return waited >= TAKE_TICKS && !fits(player, e) && inMagnet(player.getBoundingBox(), e.getBoundingBox());
    }

    /** {@link #cannotTake} for a wait that stays where it is: an item past that too, or one that floats and so never lies
     *  still, is not coming either once it had twice the time. */
    public static boolean cannotCome(Player player, ItemEntity e, long waited) {
        return cannotTake(player, e, waited) || waited >= 2 * TAKE_TICKS && !fits(player, e);
    }

    private static boolean fits(Player player, ItemEntity e) {
        return free(player) > 0 || player.getInventory().getSlotWithRemainingSpace(e.getItem()) >= 0;
    }
}
