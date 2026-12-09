package com.killer560.hub.loadoutkeybinds;

/** Where Hypixel's Loadout menu puts its twelve loadouts a page. The keybinds and the sim's wardrobe read the same table. */
public final class LoadoutSlots {

    static final int[] LOADOUT_SLOTS = {
            14, 15, 16,
            23, 24, 25,
            32, 33, 34,
            41, 42, 43
    };

    /** The menu slot holding loadout {@code n} (1-12). */
    public static int slotOf(int n) {
        return LOADOUT_SLOTS[n - 1];
    }

    /** The loadout number (1-12) whose item sits in menu slot {@code slot}, or 0 for any other slot. */
    public static int loadoutAt(int slot) {
        for (int i = 0; i < LOADOUT_SLOTS.length; i++) {
            if (LOADOUT_SLOTS[i] == slot) {
                return i + 1;
            }
        }
        return 0;
    }

    private LoadoutSlots() {
    }
}
