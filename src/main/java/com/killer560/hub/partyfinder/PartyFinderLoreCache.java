package com.killer560.hub.partyfinder;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The lore the SERVER sent for each Party Finder slot, as sent. Another mod may rewrite the live stack's lore every
 * tick, which blanked the overlay; the packet copy cannot be rewritten, so that is what gets parsed.
 * <p>
 * Holds one container's worth, replaced wholesale on new contents, so it cannot grow or serve a stale menu. An unseen
 * slot falls back to the live stack.
 */
public final class PartyFinderLoreCache {

    private static int containerId = -1;
    private static final Map<Integer, List<String>> BY_SLOT = new HashMap<>();

    private PartyFinderLoreCache() {
    }

    /** A whole container's contents arrived: forget the previous menu and record this one. */
    public static synchronized void onContent(int id, List<ItemStack> items) {
        if (id != containerId) {
            containerId = id;
            BY_SLOT.clear();
        }
        for (int slot = 0; slot < items.size(); slot++) {
            put(slot, items.get(slot));
        }
    }

    /** One slot changed. Ignored for a container with no record, so a stale id or the player's inventory (container 0) cannot wipe the open menu's lore. */
    public static synchronized void onSlot(int id, int slot, ItemStack stack) {
        if (id != containerId) return;
        put(slot, stack);
    }

    private static void put(int slot, ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            BY_SLOT.remove(slot);
            return;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null || lore.lines().isEmpty()) {
            BY_SLOT.remove(slot);
            return;
        }
        List<String> lines = new ArrayList<>(lore.lines().size());
        lore.lines().forEach(line -> lines.add(line.getString()));
        BY_SLOT.put(slot, List.copyOf(lines));
    }

    /** The server's lore for a slot, or null; a negative slot (a hovered single stack) always returns null. */
    public static synchronized List<String> serverLore(int slot) { return slot < 0 ? null : BY_SLOT.get(slot); }

    /** Called when a container closes, so nothing survives into the next menu. */
    public static synchronized void clear() {
        containerId = -1;
        BY_SLOT.clear();
    }
}
