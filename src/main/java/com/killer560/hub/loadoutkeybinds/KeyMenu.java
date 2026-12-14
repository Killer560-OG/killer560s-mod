package com.killer560.hub.loadoutkeybinds;

import com.killer560.hub.croesus.DungeonChestValuer;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The two Hypixel menus the slot keys drive: "(N/M) Loadouts" and "Wardrobe (N/M)". */
public enum KeyMenu {
    LOADOUT("Loadout Keybinds", "Loadout", "Loadout", "loadouts", LoadoutKeybindsFeature.LOADOUT_TITLE,
            LoadoutSlots.LOADOUT_SLOTS, LoadoutKeybindsFeature.NEXT_PAGE_SLOT, LoadoutKeybindsFeature.PREVIOUS_PAGE_SLOT),
    /** Nine sets a page, a column each; the row of dyes under the armor equips them. */
    WARDROBE("Wardrobe Keybinds", "Wardrobe", "Wardrobe slot", "wardrobe",
            Pattern.compile("^Wardrobe(?: ✦)?(?: \\((\\d)/(\\d)\\))?$"),
            new int[] {36, 37, 38, 39, 40, 41, 42, 43, 44}, 53, 45);

    /** What a wardrobe slot's dye says. Only READY is ever clicked: clicking EQUIPPED would take the set off. */
    enum Dye { READY, EQUIPPED, UNUSABLE }

    final String feature;
    final String menuName;
    final String noun;
    final String command;
    final Pattern title;
    final int[] slots;
    final int nextSlot;
    final int previousSlot;

    KeyMenu(String feature, String menuName, String noun, String command, Pattern title, int[] slots, int nextSlot,
            int previousSlot) {
        this.feature = feature;
        this.menuName = menuName;
        this.noun = noun;
        this.command = command;
        this.title = title;
        this.slots = slots;
        this.nextSlot = nextSlot;
        this.previousSlot = previousSlot;
    }

    KeyMenuConfig config() {
        return this == LOADOUT ? LoadoutKeybindsConfig.getInstance() : WardrobeKeybindsConfig.getInstance();
    }

    /** {page, pages} if {@code text} is this menu's title, else null. */
    int[] page(String text) {
        Matcher m = title.matcher(text);
        if (!m.find()) {
            return null;
        }
        return m.group(1) == null ? new int[] {1, 1}
                : new int[] {Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
    }

    static Dye dye(ItemStack stack) {
        if (stack.isEmpty()) {
            return Dye.UNUSABLE;
        }
        String name = DungeonChestValuer.strip(stack.getHoverName().getString()).trim().toLowerCase(Locale.ROOT);
        boolean ready = name.endsWith(": ready");
        boolean equipped = name.endsWith(": equipped");
        for (String line : DungeonChestValuer.cleanLore(stack)) {
            String l = line.trim().toLowerCase(Locale.ROOT);
            ready |= l.contains("click to equip");
            equipped |= l.equals("equipped") || l.contains("click to unequip");
        }
        return equipped ? Dye.EQUIPPED : ready ? Dye.READY : Dye.UNUSABLE;
    }
}
