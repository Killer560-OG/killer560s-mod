package com.killer560.hub.invsort;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * One saved layout: which item belongs in which inventory slot. Slot numbering is {@link net.minecraft.world.entity.player.Inventory}'s
 * own item index, 0-35 (0-8 hotbar, 9-35 main), not a container-screen index (see {@link InventorySorterExecutor#toContainerSlot}).
 * <p>
 * Only slots that held an item when saved are recorded, in scan order (0..35); an empty slot is simply not part of the
 * layout, so applying it never empties a slot. A slot may also carry an EXACT key ({@link InvSortMatch}), and a layout may
 * name FREE slots: whatever is in one stays there, never claimed, moved or put away.
 */
public final class InventoryLayout {

    /** Inventory index 8: the Skyblock Menu, dungeon map or arrows can never be removed, so the sorter treats it as always
     *  Free: never a source, a target, fetched into or put away. */
    public static final int LOCKED_SLOT = 8;

    private final String name;
    private final Map<Integer, String> slotIdentities;
    /** Slot -&gt; vanilla item id of the item saved there, so the editor can draw it when it is not in the inventory. Optional. */
    private final Map<Integer, String> slotIcons;
    /** Slot -&gt; exact key ({@link InvSortMatch#exact}) of the very item saved there. Optional: a slot without one matches any copy of its id. */
    private final Map<Integer, String> slotExact;
    /** Slot -> how many the slot held when the layout was saved (absent: an older layout, amount unknown). */
    private final Map<Integer, Integer> slotCounts;
    /** Slot -&gt; the item's look as a {@code StorageSearchNbtCodec} blob, so an item not held draws the same icon. Optional. */
    private final Map<Integer, String> slotLooks = new LinkedHashMap<>();
    /** Slots the layout leaves alone (see the class doc). */
    private final Set<Integer> freeSlots;
    /** Storage mode: before sorting, take the layout's missing items out of storage. */
    private final boolean fetchFromStorage;
    /** Storage mode's dump page ({@code enderchest_3}, {@code backpack_5}): items in the inventory that the layout does
     *  not use are shift-clicked into it first. Null for none. */
    private final String dumpPage;
    /** The Hypixel loadout (1..{@link #MAX_LOADOUT}) applying the layout selects first, or 0 for none. */
    private final int loadout;
    /** Slot Binds of this layout, {slotA, slotB} container slots ({@code SlotBindsConfig.legal}), in the order made. */
    private final java.util.List<int[]> binds = new java.util.ArrayList<>();

    /** Any /loadouts page, as far as Loadout Keybinds can page. */
    public static final int MAX_LOADOUT = com.killer560.hub.loadoutkeybinds.LoadoutKeybindsFeature.MAX_LOADOUT;

    public InventoryLayout(String name, Map<Integer, String> slotIdentities) {
        this(name, slotIdentities, Map.of());
    }

    public InventoryLayout(String name, Map<Integer, String> slotIdentities, Map<Integer, String> slotIcons) {
        this(name, slotIdentities, slotIcons, false, null);
    }

    public InventoryLayout(String name, Map<Integer, String> slotIdentities, Map<Integer, String> slotIcons,
                           boolean fetchFromStorage, String dumpPage) {
        this(name, slotIdentities, slotIcons, Map.of(), Set.of(), fetchFromStorage, dumpPage);
    }

    public InventoryLayout(String name, Map<Integer, String> slotIdentities, Map<Integer, String> slotIcons,
                           Map<Integer, String> slotExact, Set<Integer> freeSlots, boolean fetchFromStorage,
                           String dumpPage) {
        this(name, slotIdentities, slotIcons, slotExact, freeSlots, fetchFromStorage, dumpPage, 0);
    }

    public InventoryLayout(String name, Map<Integer, String> slotIdentities, Map<Integer, String> slotIcons,
                           Map<Integer, String> slotExact, Set<Integer> freeSlots, boolean fetchFromStorage,
                           String dumpPage, int loadout) {
        this(name, slotIdentities, slotIcons, slotExact, freeSlots, fetchFromStorage, dumpPage, loadout, Map.of());
    }

    public InventoryLayout(String name, Map<Integer, String> slotIdentities, Map<Integer, String> slotIcons,
                           Map<Integer, String> slotExact, Set<Integer> freeSlots, boolean fetchFromStorage,
                           String dumpPage, int loadout, Map<Integer, Integer> slotCounts) {
        this(name, slotIdentities, slotIcons, slotExact, freeSlots, fetchFromStorage, dumpPage, loadout, slotCounts, Map.of());
    }

    public InventoryLayout(String name, Map<Integer, String> slotIdentities, Map<Integer, String> slotIcons,
                           Map<Integer, String> slotExact, Set<Integer> freeSlots, boolean fetchFromStorage,
                           String dumpPage, int loadout, Map<Integer, Integer> slotCounts, Map<Integer, String> looks) {
        this(name, slotIdentities, slotIcons, slotExact, freeSlots, fetchFromStorage, dumpPage, loadout, slotCounts, looks, List.of());
    }

    public InventoryLayout(String name, Map<Integer, String> slotIdentities, Map<Integer, String> slotIcons,
                           Map<Integer, String> slotExact, Set<Integer> freeSlots, boolean fetchFromStorage,
                           String dumpPage, int loadout, Map<Integer, Integer> slotCounts, Map<Integer, String> looks,
                           List<int[]> binds) {
        for (int[] b : binds) {
            if (b.length == 2 && com.killer560.hub.slotbinds.SlotBindsConfig.legal(b[0], b[1])
                    && this.binds.stream().noneMatch(o -> o[0] == b[0] && o[1] == b[1] || o[0] == b[1] && o[1] == b[0])) {
                this.binds.add(new int[]{b[0], b[1]});
            }
        }
        this.slotCounts = new LinkedHashMap<>();
        slotCounts.forEach((k, v) -> {
            if (v != null && v > 0 && v <= 64 && slotIdentities.containsKey(k)) {
                this.slotCounts.put(k, v);
            }
        });
        this.loadout = loadout >= 1 && loadout <= MAX_LOADOUT ? loadout : 0;
        this.name = name;
        this.slotIdentities = new LinkedHashMap<>(slotIdentities);
        this.slotIdentities.remove(LOCKED_SLOT); // the last hotbar slot is Hypixel's locked item: no layout holds it
        this.slotIcons = new LinkedHashMap<>(slotIcons);
        this.slotIcons.remove(LOCKED_SLOT);
        looks.forEach((k, v) -> {
            if (v != null && this.slotIdentities.containsKey(k)) {
                this.slotLooks.put(k, v);
            }
        });
        this.slotExact = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> e : slotExact.entrySet()) {
            // Only for a slot the layout has, and only when it is that slot's item.
            String id = this.slotIdentities.get(e.getKey());
            if (id != null && e.getValue() != null && InvSortMatch.isExact(e.getValue())
                    && InvSortMatch.id(e.getValue()).equalsIgnoreCase(id)) {
                this.slotExact.put(e.getKey(), e.getValue());
            }
        }
        this.freeSlots = new TreeSet<>();
        for (int s : freeSlots) {
            if (s >= 0 && s < 36 && s != LOCKED_SLOT && !this.slotIdentities.containsKey(s)) {
                this.freeSlots.add(s);
            }
        }
        this.fetchFromStorage = fetchFromStorage;
        this.dumpPage = dumpPage == null || dumpPage.isBlank() ? null : dumpPage;
    }

    /** The same slots under another name. */
    public InventoryLayout renamed(String newName) {
        return new InventoryLayout(newName, slotIdentities, slotIcons, slotExact, freeSlots, fetchFromStorage, dumpPage, loadout, slotCounts, slotLooks, binds);
    }

    /** The same slots with other storage-mode settings. */
    public InventoryLayout withStorage(boolean fetch, String dump) {
        return new InventoryLayout(name, slotIdentities, slotIcons, slotExact, freeSlots, fetch, dump, loadout, slotCounts, slotLooks, binds);
    }

    /** The same layout with these Slot Binds. */
    public InventoryLayout withBinds(List<int[]> newBinds) {
        return new InventoryLayout(name, slotIdentities, slotIcons, slotExact, freeSlots, fetchFromStorage, dumpPage, loadout, slotCounts, slotLooks, newBinds);
    }

    /** This layout's Slot Binds, read-only. */
    public List<int[]> binds() {
        return java.util.Collections.unmodifiableList(binds);
    }

    /** The same layout selecting Hypixel loadout {@code n} (1..12) when applied; 0 for none. */
    public InventoryLayout withLoadout(int n) {
        return new InventoryLayout(name, slotIdentities, slotIcons, slotExact, freeSlots, fetchFromStorage, dumpPage, n, slotCounts, slotLooks, binds);
    }

    /** The Hypixel loadout applying this layout selects first (1..12), or 0 for none. */
    public int loadout() {
        return loadout;
    }

    public boolean fetchFromStorage() {
        return fetchFromStorage;
    }

    /** The dump page's local id ({@code enderchest_3} / {@code backpack_5}), or null. */
    public String dumpPage() {
        return dumpPage;
    }

    /** Whether applying it visits storage first. */
    public boolean usesStorage() {
        return fetchFromStorage || dumpPage != null;
    }

    /** The vanilla item id saved for {@code slot}'s icon, or null. */
    public String iconAt(int slot) {
        return slotIcons.get(slot);
    }

    /** Slot -&gt; saved look blob (see {@code slotLooks}); empty for an older layout. */
    public Map<Integer, String> looks() {
        return java.util.Collections.unmodifiableMap(slotLooks);
    }

    public Map<Integer, String> icons() {
        return java.util.Collections.unmodifiableMap(slotIcons);
    }

    /** Unmodifiable view, slot -&gt; exact key, for the slots that have one. */
    public Map<Integer, String> exactKeys() {
        return java.util.Collections.unmodifiableMap(slotExact);
    }

    /** Slot -&gt; what must be there: the exact key where the slot has one, else its id. What every matcher uses. */
    public Map<Integer, String> wants() {
        Map<Integer, String> out = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> e : slotIdentities.entrySet()) {
            out.put(e.getKey(), slotExact.getOrDefault(e.getKey(), e.getValue()));
        }
        return out;
    }

    /** Slot -> amount held when saved; empty for a layout saved before amounts were kept. */
    public Map<Integer, Integer> counts() {
        return java.util.Collections.unmodifiableMap(slotCounts);
    }

    /** The exact key, else the id, for {@code slot}; null when the layout does not manage it. */
    public String wantAt(int slot) {
        String exact = slotExact.get(slot);
        return exact != null ? exact : slotIdentities.get(slot);
    }

    /** Slots left alone, in order. */
    public Set<Integer> freeSlots() {
        return java.util.Collections.unmodifiableSet(freeSlots);
    }

    public boolean isFree(int slot) {
        return slot == LOCKED_SLOT || freeSlots.contains(slot);
    }

    public String name() {
        return name;
    }

    /** Unmodifiable view, slot -&gt; Skyblock (or name-fallback) identity, in save order. */
    public Map<Integer, String> entries() {
        return java.util.Collections.unmodifiableMap(slotIdentities);
    }

    /** The identity this layout wants at {@code slot}, or null if the layout doesn't manage that slot. */
    public String identityAt(int slot) {
        return slotIdentities.get(slot);
    }

    /** How many slots name an item by its id alone: any copy of that id fills them. */
    public int looseSlots() {
        return slotIdentities.size() - slotExact.size();
    }

    public int size() {
        return slotIdentities.size();
    }

    public boolean isEmpty() {
        return slotIdentities.isEmpty();
    }
}
