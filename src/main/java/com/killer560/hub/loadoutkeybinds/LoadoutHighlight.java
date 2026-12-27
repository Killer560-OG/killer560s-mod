package com.killer560.hub.loadoutkeybinds;

import com.killer560.hub.util.SlotHighlights;
import com.killer560.hub.util.SlotStyles;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModLog;
import org.slf4j.Logger;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Highlight Selected Loadout: in Hypixel's "(N/M) Loadouts" menu the loadout he has on gets a green slot background and
 * border behind the item (drawn from {@code loadoutkeybinds/mixin/LoadoutSlotMixin}). Draw-only: no click, no packet.
 *
 * <p>Hypixel marks the loadout he has on by leaving "Left-click to equip!" off its lore: a saved loadout ("Right-click to
 * edit") without it is on. Two saved loadouts with the same gear both lose the line; the last "You equipped Loadout N!"
 * chat line picks between them. With no saved-loadout lore on the page the chat line alone decides, placed on its page
 * (twelve a page, {@link LoadoutKeybindsFeature#LOADOUT_SLOTS} order); a renamed loadout is announced by name and
 * matched to the slot with that item name. The chat lines are anchored, so a player's message cannot set them.
 */
public final class LoadoutHighlight {

    // A strong fill, and a 2 px border on the slot's edge (x-1..x+17), outside the 16 px the item icon covers.
    private static final int FILL = 0xB0FFAA00;
    private static final int BORDER = 0xFFFFAA00;
    /** Hypixel's line; anchored with a bounded number, so "[VIP] Bob: You equipped Loadout 3!" never matches. */
    private static final Pattern EQUIPPED = Pattern.compile("^You equipped Loadout (\\d{1,2})!$");
    /** A renamed loadout's line: "You equipped Dwarven Coms!" (anchored and bounded like the numbered one). */
    private static final Pattern EQUIPPED_NAMED = Pattern.compile("^You equipped (.{1,32})!$");
    /** Hypixel's other answer to a loadout click: the one asked for is on. */
    private static final Pattern ALREADY_EQUIPPED = Pattern.compile("^.{1,32} is already equipped!$");
    private static final Logger LOGGER = ModLog.get("killer560smod-loadoutkeybinds");

    /** The loadout number Hypixel last said he equipped, or 0. */
    private static volatile int lastEquipped = 0;
    /** The name Hypixel last said he equipped (a renamed loadout), or null; excludes {@link #lastEquipped}. */
    private static volatile String lastName = null;
    /** Bumped by every equip line, so the slot cache knows to look again. */
    private static volatile int equipVersion = 0;
    private static boolean loreLogged;

    private static Object cachedScreen;
    private static ItemStack[] cachedStacks = new ItemStack[0];
    private static int cachedSlot = -1;
    private static int cachedFor = -1;

    private LoadoutHighlight() {
    }

    static void register() {
        ChatObserver.subscribe(message -> {
            String plain = ChatObserver.strip(message).trim();
            Matcher m = EQUIPPED.matcher(plain);
            if (m.matches()) {
                setEquipped(Integer.parseInt(m.group(1)), null);
            } else if ((m = EQUIPPED_NAMED.matcher(plain)).matches()) {
                setEquipped(0, m.group(1).trim());
            } else if (ALREADY_EQUIPPED.matcher(plain).matches()) {
                equipVersion++;
            }
        });
    }

    static int equipVersion() {
        return equipVersion;
    }

    private static void setEquipped(int number, String name) {
        lastEquipped = number;
        lastName = name;
        equipVersion++;
    }

    /** Whether lore lines (codes stripped) are a saved loadout's, and whether it is the one on (also the testkit's hook). */
    private static boolean saved(List<String> lore) {
        for (String l : lore) {
            if (l.toLowerCase(Locale.ROOT).contains("right-click to edit")) {
                return true;
            }
        }
        return false;
    }

    public static boolean selected(List<String> lore) {
        return !equippable(lore) && saved(lore);
    }

    /** A loadout that a click puts on: its lore offers it. */
    static boolean equippable(List<String> lore) {
        for (String l : lore) {
            if (l.toLowerCase(Locale.ROOT).contains("click to equip")) {
                return true;
            }
        }
        return false;
    }

    /** The menu slot index of the loadout that is on in {@code screen}, or -1. */
    public static int selectedSlot(AbstractContainerScreen<?> screen) {
        LoadoutKeybindsConfig cfg = LoadoutKeybindsConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isHighlightSelected()) {
            return -1;
        }
        Matcher title = LoadoutKeybindsFeature.LOADOUT_TITLE.matcher(screen.getTitle().getString());
        if (!title.find()) {
            return -1;
        }
        var slots = screen.getMenu().slots;
        boolean changed = cachedScreen != screen || cachedFor != equipVersion;
        if (cachedStacks.length != LoadoutKeybindsFeature.LOADOUT_SLOTS.length) {
            cachedStacks = new ItemStack[LoadoutKeybindsFeature.LOADOUT_SLOTS.length];
        }
        for (int i = 0; i < LoadoutKeybindsFeature.LOADOUT_SLOTS.length && !changed; i++) {
            int s = LoadoutKeybindsFeature.LOADOUT_SLOTS[i];
            if (s < slots.size() && slots.get(s).getItem() != cachedStacks[i]) {
                changed = true;
            }
        }
        if (!changed) {
            return cachedSlot;
        }
        cachedScreen = screen;
        cachedFor = equipVersion;
        int said = chatSlot(slots, Integer.parseInt(title.group(1)));
        int found = -1;
        boolean anySaved = false;
        for (int i = 0; i < LoadoutKeybindsFeature.LOADOUT_SLOTS.length; i++) {
            int s = LoadoutKeybindsFeature.LOADOUT_SLOTS[i];
            ItemStack stack = s < slots.size() ? slots.get(s).getItem() : ItemStack.EMPTY;
            cachedStacks[i] = stack;
            if (stack.isEmpty()) {
                continue;
            }
            List<String> lore = DungeonChestValuer.cleanLore(stack);
            if (!loreLogged) {
                loreLogged = true;
                LOGGER.info("[LoadoutHighlight] first loadout slot lore read: slot {} \"{}\" {}", s,
                        DungeonChestValuer.strip(stack.getHoverName().getString()), lore);
            }
            anySaved |= saved(lore);
            if (selected(lore) && (found < 0 || s == said)) {
                found = s;
            }
        }
        cachedSlot = anySaved ? found : said;
        return cachedSlot;
    }

    /** The slot the last "You equipped ...!" line names on this page, or -1. */
    private static int chatSlot(List<Slot> slots, int page) {
        String name = lastName;
        if (name != null) {
            for (int s : LoadoutKeybindsFeature.LOADOUT_SLOTS) {
                if (s < slots.size() && name.equals(DungeonChestValuer.strip(slots.get(s).getItem().getHoverName().getString()).trim())) {
                    return s;
                }
            }
            return -1;
        }
        int i = lastEquipped - 1 - (page - 1) * LoadoutKeybindsFeature.LOADOUT_SLOTS.length;
        if (lastEquipped > 0 && i >= 0 && i < LoadoutKeybindsFeature.LOADOUT_SLOTS.length) {
            int s = LoadoutKeybindsFeature.LOADOUT_SLOTS[i];
            if (s < slots.size() && !slots.get(s).getItem().isEmpty()) {
                return s;
            }
        }
        return -1;
    }

    public static void drawSlot(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen, Slot slot) {
        if (slot.container instanceof net.minecraft.world.entity.player.Inventory) {
            return;
        }
        int s = selectedSlot(screen);
        if (s >= 0 && slot.index == s && SlotHighlights.claim(SlotHighlights.Layer.LOADOUT, slot)) {
            int x = slot.x;
            int y = slot.y;
            int fill = SlotHighlights.drew(SlotHighlights.Layer.LOADOUT, com.killer560.hub.gui.ThemeAccent.accent(FILL));
            if (SlotStyles.fills(SlotHighlights.Layer.LOADOUT)) {
                graphics.fill(x, y, x + 16, y + 16, fill);
            }
            if (SlotStyles.outlines(SlotHighlights.Layer.LOADOUT)) {
                int border = com.killer560.hub.gui.ThemeAccent.accent(BORDER);
                graphics.fill(x - 1, y - 1, x + 17, y + 1, border);
                graphics.fill(x - 1, y + 15, x + 17, y + 17, border);
                graphics.fill(x - 1, y + 1, x + 1, y + 15, border);
                graphics.fill(x + 15, y + 1, x + 17, y + 15, border);
            }
            highlightDraws++;
        }
    }

    private static long highlightDraws = 0;

    public static long highlightDraws() {
        return highlightDraws;
    }

    public static int lastEquippedLoadout() {
        return lastEquipped;
    }

    /** Which loadout Hypixel last said he equipped: "#N", the name of a renamed one, or "" before any line. */
    public static String equippedKey() {
        return lastEquipped > 0 ? "#" + lastEquipped : lastName != null ? lastName : "";
    }

    public static void setLastEquippedForTest(int n) {
        setEquipped(n, null);
    }
}
