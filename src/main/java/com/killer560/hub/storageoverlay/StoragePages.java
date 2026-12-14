package com.killer560.hub.storageoverlay;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.Scoreboard;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What every feature reads about Hypixel's storage pages (inventory library): titles, cache keys, the capture of an
 *  opened page into {@link StorageOverlayCache}, and the hooks the Storage Overlay and the scanner answer. */
public final class StoragePages {

    private static final Logger LOGGER = ModLog.get("killer560smod-storageoverlay");

    /** Hypixel titles: "Ender Chest (3/9)" or "Ender Chest ✦ (3/9)", and "<Backpack Name> (Slot #5)" or "... ✦ (Slot #5)". */
    private static final Pattern ENDER_CHEST_TITLE = Pattern.compile("^Ender Chest (?:✦ )?\\(([1-9])/[1-9]\\)$");
    private static final Pattern BACKPACK_TITLE = Pattern.compile("^.+Backpack (?:✦ )?\\(Slot #([0-9]+)\\)$");

    /** Wardrobe title, e.g. "(1/6) Armor Sets". Unlike Ender Chest/Backpack it is NOT in {@link #storageKeyForTitle} or
     *  {@link #shouldHideVanilla}: see {@link #captureWardrobeIfChanged}. */
    private static final Pattern WARDROBE_TITLE = Pattern.compile("^\\(([1-9][0-9]*)/[1-9][0-9]*\\) Armor Sets$");

    /** Slots 36-44 of a Wardrobe page's 45-slot container: its 9 quick-swap armor-set icons. */
    private static final int WARDROBE_SET_SLOT_START = 36;
    private static final int WARDROBE_SET_SLOT_COUNT = 9;

    /** The overview menu's title: slots 9-17 hold one icon per Ender Chest page and 27-44 one per Backpack. */
    public static final String OVERVIEW_TITLE = "Storage";

    /** Best-effort profile name from the sidebar scoreboard; a failed parse falls back to a fixed placeholder, never a guess. */
    private static final Pattern PROFILE_LINE = Pattern.compile("(?i)profile:\\s*(\\S+)");

    /** The Storage Overlay's answers; the defaults are a jar without it. */
    public interface Overlay {
        /** Points the grid at one cached slot and scrolls to it. */
        default void highlightItem(String key, int contentIndex, long durationMs) {
        }

        /** Narrows the grid to one storage (null clears it). */
        default void setFocus(String key) {
        }

        /** Where Dump Into Chest sits beside the grid on this screen, or null. */
        default int[] dumpSlot(Object screen) {
            return null;
        }

        /** Where Take All From Chest sits beside the grid on this screen, or null. */
        default int[] takeSlot(Object screen) {
            return null;
        }
    }

    private static final Overlay NO_OVERLAY = new Overlay() {
    };
    private static Overlay overlay = NO_OVERLAY;

    public static Overlay overlay() { return overlay; }

    public static void overlay(Overlay installed) { overlay = installed == null ? NO_OVERLAY : installed; }

    /** The overlay is in this jar and switched on: it draws tracked storage screens itself. */
    public static boolean overlayOn() {
        return overlay != NO_OVERLAY && StorageOverlayConfig.getInstance().isEnabled();
    }

    /** {@link #overlayOn} and this title is one the overlay hides and redraws. */
    public static boolean overlayHides(String title) { return overlayOn() && shouldHideVanilla(title); }

    public static boolean overlayHides(Component title) { return overlayOn() && shouldHideVanilla(title); }

    /** Storage Item Search's Scan All; without one the overlay shows no Scan All button. */
    public interface Scan {
        /** Pages planned, or -1 until the Storage menu is read. */
        int pagesTotal();

        int pagesDone();

        /** Starts a storage-only scan. */
        void start();
    }

    public static Scan scan;

    /** Opens Storage Item Search from the overlay's Search button; null = no button. */
    public static Runnable searchOpener;

    /** Width a feature's extra side button needs beside the grid (Dump Into Chest); 0 = none. */
    public static IntSupplier sideButtonWidth = () -> 0;

    /** Draws an item's tooltip for a grid that shows items itself; Price Tooltip's answer adds its lines. */
    public interface ItemTooltip {
        void draw(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font, ItemStack stack, int x, int y);
    }

    public static ItemTooltip itemTooltip = (graphics, font, stack, x, y) -> graphics.setTooltipForNextFrame(font,
            Screen.getTooltipFromItem(Minecraft.getInstance(), stack), stack.getTooltipImage(), x, y,
            stack.get(net.minecraft.core.component.DataComponents.TOOLTIP_STYLE));

    /** The strip a search bar keeps clear on this screen as {x0, y0, x1, y1}, or null (Inventory Search). */
    public static java.util.function.Function<Screen, int[]> searchBarRect = screen -> null;

    /** A feature's marks on the stacks the overlay's grid draws (Auto Reclaim). */
    public interface GridMarks {
        /** Fills behind the stack at x, y when it is a match; true when it was. */
        boolean highlight(GuiGraphicsExtractor graphics, ItemStack stack, int x, int y);

        /** Whether {@code stack} is a mark, without drawing it (a higher highlight holds the cell). */
        default boolean matches(ItemStack stack) {
            return false;
        }

        /** The outline color for a page panel that holds a match. */
        int panelColor();
    }

    public static GridMarks gridMarks = new GridMarks() {
        @Override
        public boolean highlight(GuiGraphicsExtractor graphics, ItemStack stack, int x, int y) { return false; }

        @Override
        public int panelColor() { return 0; }
    };

    private static boolean registered;

    private StoragePages() {
    }

    /** Starts the page capture; every feature that reads the cache may call it. */
    public static void register() {
        if (registered) return;
        registered = true;
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> onScreenOpen(screen));
    }

    /** Called for every screen that opens. Makes the first capture attempt only: the items have not synced yet, so
     *  the overlay retries every frame and this retries every tick without it. */
    private static void onScreenOpen(Screen screen) {
        try {
            if (!(screen instanceof AbstractContainerScreen<?> containerScreen)) return;
            if (!(containerScreen.getMenu() instanceof ChestMenu menu)) return;
            String title = containerScreen.getTitle().getString();
            if (title.equals(OVERVIEW_TITLE)) {
                scanOverview(menu);
                return;
            }
            // The Wardrobe is captured into the same cache but kept out of storageKeyForTitle/shouldHideVanilla.
            String wardrobeKey = wardrobeKeyForTitle(title);
            if (wardrobeKey != null) {
                captureWardrobeIfChanged(menu, wardrobeKey);
                ScreenEvents.afterTick(screen).register(s -> {
                    try {
                        captureWardrobeIfChanged(menu, wardrobeKey);
                    } catch (Exception e) {
                        LOGGER.error("Failed to re-log wardrobe screen", e);
                    }
                });
                return;
            }
            String key = storageKeyForTitle(title);
            if (key == null) return;
            captureIfChanged(menu, key);
            // The overlay re-captures per frame while it draws; without it, re-capture every tick
            // (the init capture is before the contents packet, and Storage Search reads this cache).
            ScreenEvents.afterTick(screen).register(s -> {
                try {
                    if (!overlayOn()) {
                        captureIfChanged(menu, key);
                    }
                } catch (Exception e) {
                    LOGGER.error("Failed to re-log storage screen", e);
                }
            });
        } catch (Exception e) {
            LOGGER.error("Failed to log storage screen", e);
        }
    }

    /** Persists {@code menu}'s top slots under {@code key} only if they differ from the cache (by item and count); cheap
     *  enough to call every frame. */
    public static void captureIfChanged(ChestMenu menu, String key) {
        // An entirely empty chrome row (slots 0-8) means the contents have not synced yet: skip, or a good page is overwritten.
        boolean synced = false;
        for (Slot slot : menu.slots) {
            if (slot.index < 9 && slot.hasItem()) {
                synced = true;
                break;
            }
        }
        if (!synced) return;
        int containerSlotCount = Math.max(0, menu.slots.size() - 36);
        // Slots 0-8 are Hypixel's menu chrome (Go Back, sort arrow, glass panes), never contents.
        StorageOverlayCache cache = StorageOverlayCache.getInstance();
        // Compared in place against the cache's read-only list (every frame on an open page); copies only when stored.
        List<ItemStack> cached = cache.peek(key);
        if (cached != null && matchesSlots(cached, menu, 9, containerSlotCount - 9)) return;
        List<ItemStack> contents = new ArrayList<>();
        for (Slot slot : menu.slots) {
            if (slot.index < 9) continue;
            if (slot.index >= containerSlotCount) break;
            ItemStack stack = slot.getItem();
            contents.add(stack == null || stack.isEmpty() ? ItemStack.EMPTY : stack.copy());
        }
        cache.put(key, contents);
    }

    /** The cache key for a Wardrobe page title, else null; separate from {@link #storageKeyForTitle} on purpose. */
    private static String wardrobeKeyForTitle(String title) {
        Matcher m = WARDROBE_TITLE.matcher(title);
        return m.matches() ? storageKey("wardrobe_" + m.group(1)) : null;
    }

    /**
     * Records a Wardrobe page's 9 set icons into the grid's cache. The Wardrobe screen itself stays vanilla: it has
     * functional slots (equip, navigation) this overlay has no model for, so hiding and redrawing it would blank them.
     */
    private static void captureWardrobeIfChanged(ChestMenu menu, String key) {
        if (menu.slots.size() < WARDROBE_SET_SLOT_START + WARDROBE_SET_SLOT_COUNT) {
            return; // not the 45-slot layout: never guess at another
        }
        boolean synced = false;
        for (int i = 0; i < WARDROBE_SET_SLOT_COUNT; i++) {
            ItemStack stack = menu.slots.get(WARDROBE_SET_SLOT_START + i).getItem();
            if (stack != null && !stack.isEmpty()) {
                synced = true;
                break;
            }
        }
        if (!synced) {
            return; // not synced yet
        }
        StorageOverlayCache cache = StorageOverlayCache.getInstance();
        List<ItemStack> cached = cache.peek(key);
        if (cached != null && matchesSlots(cached, menu, WARDROBE_SET_SLOT_START, WARDROBE_SET_SLOT_COUNT)) return;
        List<ItemStack> contents = new ArrayList<>(WARDROBE_SET_SLOT_COUNT);
        for (int i = 0; i < WARDROBE_SET_SLOT_COUNT; i++) {
            ItemStack stack = menu.slots.get(WARDROBE_SET_SLOT_START + i).getItem();
            contents.add(stack == null ? ItemStack.EMPTY : stack.copy());
        }
        cache.put(key, contents);
    }

    /** Whether {@code cached} holds, in order, exactly the {@code count} live stacks of {@code menu}'s slots starting at
     *  {@code first} (by emptiness, count and item). */
    private static boolean matchesSlots(List<ItemStack> cached, ChestMenu menu, int first, int count) {
        if (count < 0 || cached.size() != count || menu.slots.size() < first + count) return false;
        for (int i = 0; i < count; i++) {
            if (!sameStack(cached.get(i), menu.slots.get(first + i).getItem())) return false;
        }
        return true;
    }

    private static boolean sameStack(ItemStack sa, ItemStack sb) {
        boolean emptyA = sa == null || sa.isEmpty();
        boolean emptyB = sb == null || sb.isEmpty();
        return emptyA || emptyB ? emptyA == emptyB : sa.getCount() == sb.getCount() && sa.getItem().equals(sb.getItem());
    }

    /** Reads the "Storage" overview's icons (slots 9-17 Ender Chest pages, 27-44 Backpacks) and marks or unmarks each page
     *  as known to exist; an owned page counts, a locked page or empty backpack slot does not. Never overwrites contents. */
    public static void scanOverview(ChestMenu menu) {
        // Not synced yet: every icon reads empty, which would un-mark every known page and rewrite the cache per page.
        boolean synced = false;
        int top = Math.max(0, menu.slots.size() - 36);
        for (int i = 0; i < top; i++) {
            if (menu.slots.get(i).hasItem()) {
                synced = true;
                break;
            }
        }
        if (!synced) return;
        if (menu != overviewMenu) {
            overviewMenu = menu;
            java.util.Arrays.fill(overviewStacks, null);
        }
        StorageOverlayCache cache = StorageOverlayCache.getInstance();
        for (Slot slot : menu.slots) {
            // Every frame: classify an icon only when its stack object changed (the server replaces stacks, never edits).
            int index = slot.index;
            if (index < 9 || index >= 45 || (index >= 18 && index < 27)) continue;
            ItemStack seen = slot.getItem();
            if (overviewStacks[index] == seen) continue;
            overviewStacks[index] = seen;
            String key = overviewSlotToKey(index);
            if (key == null) continue;
            boolean owned = StoragePageSlots.classify(slot.getItem()) == StoragePageSlots.Kind.PAGE;
            if (owned) {
                cache.markKnown(key);
            } else {
                cache.unmarkKnown(key);
            }
        }
    }

    private static ChestMenu overviewMenu;
    private static final ItemStack[] overviewStacks = new ItemStack[45];

    private static String overviewSlotToKey(int slotIndex) {
        if (slotIndex >= 9 && slotIndex < 18) return storageKey("enderchest_" + (slotIndex - 8));
        if (slotIndex >= 27 && slotIndex < 45) return storageKey("backpack_" + (slotIndex - 26));
        return null;
    }

    /** A Hypixel Ender Chest page or backpack title (Inventory Walk's Carry In Chests asks per click). */
    public static boolean isStoragePageTitle(String title) {
        return ENDER_CHEST_TITLE.matcher(title).matches() || BACKPACK_TITLE.matcher(title).matches();
    }

    /** The composite cache key for an Ender Chest page or Backpack title, else null. */
    public static String storageKeyForTitle(String title) {
        Matcher chest = ENDER_CHEST_TITLE.matcher(title);
        if (chest.matches()) return storageKey("enderchest_" + chest.group(1));
        Matcher backpack = BACKPACK_TITLE.matcher(title);
        if (backpack.matches()) return storageKey("backpack_" + backpack.group(1));
        return null;
    }

    /** Whether the vanilla background and slots are hidden for this title: a tracked page or the "Storage" overview. */
    public static boolean shouldHideVanilla(String title) {
        // Asked once per slot per frame by the hide mixins, so it is the title match alone, memoized until the title changes.
        HideMemo memo = hideMemo;
        if (memo != null && memo.title.equals(title)) return memo.hide;
        boolean hide = ENDER_CHEST_TITLE.matcher(title).matches() || BACKPACK_TITLE.matcher(title).matches()
                || title.equals(OVERVIEW_TITLE);
        hideMemo = new HideMemo(title, hide, null);
        return hide;
    }

    /** {@link #shouldHideVanilla(String)} for a screen title, without flattening it to a string per slot per frame. */
    public static boolean shouldHideVanilla(Component title) {
        HideMemo memo = hideMemo;
        if (memo != null && memo.component == title && title != null) return memo.hide;
        String text = title == null ? "" : title.getString();
        boolean hide = shouldHideVanilla(text);
        hideMemo = new HideMemo(text, hide, title);
        return hide;
    }

    /** One immutable record, swapped whole, so a reader never sees one title's answer for another. */
    private record HideMemo(String title, boolean hide, Component component) {
    }

    private static volatile HideMemo hideMemo;

    public static void drawSideButton(GuiGraphicsExtractor graphics, int x, int y, int w, int h, String label,
                                        int mouseX, int mouseY) {
        StorageOverlayConfig cfg = StorageOverlayConfig.getInstance();
        var font = Minecraft.getInstance().font;
        boolean hovered = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
        com.killer560.hub.gui.PanelColours theme = cfg.colours();
        int bg = hovered ? theme.buttonHoverBg() : theme.panelBg();
        int border = hovered ? theme.hoverBorder() : theme.border();
        int textColor = theme.text();
        graphics.fill(x, y, x + w, y + h, bg);
        graphics.outline(x, y, w, h, border);
        graphics.text(font, label, x + (w - font.width(label)) / 2, y + (h - font.lineHeight) / 2 + 1, textColor);
    }

    /** Readable default built from the key ("enderchest_3" -> "Ender Chest #3"); the settings tab pre-fills it too. */
    public static String defaultLabelFor(String key, String prefix) {
        String local = key.substring(prefix.length() + 1);
        if (local.startsWith("enderchest_")) return "Ender Chest #" + local.substring("enderchest_".length());
        if (local.startsWith("backpack_")) return "Backpack #" + local.substring("backpack_".length());
        return local.startsWith("wardrobe_") ? "Wardrobe #" + local.substring("wardrobe_".length()) : local;
    }

    /** Composite cache key: account UUID, SkyBlock profile and the storage's local id (see {@link StorageOverlayCache}). */
    public static String storageKey(String localId) { return accountProfilePrefix() + "|" + localId; }

    /** The account and profile part of {@link #storageKey}, for listing the current profile's storages. */
    public static String accountProfilePrefix() {
        Minecraft client = Minecraft.getInstance();
        java.util.UUID id = client.getUser() != null ? client.getUser().getProfileId() : null;
        String profile = currentProfileName();
        if (!client.isSameThread()) return (id != null ? id.toString() : "unknown-account") + "|" + profile;
        // Rebuilt only when the account or profile changes (the name String is the memoized one, so identity is exact).
        if (profile != prefixProfile || !java.util.Objects.equals(id, prefixId) || prefixValue == null) {
            prefixValue = (id != null ? id.toString() : "unknown-account") + "|" + profile;
            prefixProfile = profile;
            prefixId = id;
        }
        return prefixValue;
    }

    private static String currentProfileName() {
        String sidebar = readSidebarText();
        if (Minecraft.getInstance().isSameThread() && sidebar == profileFor) return profileValue;
        Matcher m = PROFILE_LINE.matcher(sidebar);
        String profile = m.find() ? m.group(1) : "unknown-profile";
        if (Minecraft.getInstance().isSameThread()) {
            profileFor = sidebar;
            profileValue = profile;
        }
        return profile;
    }

    // The prefix is asked ~27 times a frame on the overview. The sidebar text depends only on the objective, its title,
    // the Language and each entry's owner and display Component, which the server replaces rather than edits, so it is
    // rebuilt only when one is a different object; the profile name and prefix are kept per text. Client thread only.
    private static Object[] sidebarKey = new Object[0];
    private static String sidebarText = "";
    private static String profileFor;
    private static String profileValue;
    private static String prefixProfile;
    private static java.util.UUID prefixId;
    private static String prefixValue;

    private static String readSidebarText() {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) return "";
        Scoreboard scoreboard = client.level.getScoreboard();
        Objective sidebar = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (sidebar == null) return "";
        java.util.Collection<PlayerScoreEntry> entries = scoreboard.listPlayerScores(sidebar);
        boolean memo = client.isSameThread();
        net.minecraft.network.chat.Component title = sidebar.getDisplayName();
        net.minecraft.locale.Language language = net.minecraft.locale.Language.getInstance();
        if (memo) {
            Object[] key = sidebarKey;
            boolean same = key.length == 3 + 2 * entries.size() && key[0] == sidebar && key[1] == title
                    && key[2] == language;
            if (same) {
                int k = 3;
                for (PlayerScoreEntry entry : entries) {
                    if (key[k++] != entry.owner() || key[k++] != entry.display()) {
                        same = false;
                        break;
                    }
                }
            }
            if (same) return sidebarText;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(title.getString()).append('\n');
        for (PlayerScoreEntry entry : entries) {
            sb.append(entry.display() != null ? entry.display().getString() : entry.owner()).append('\n');
        }
        String text = sb.toString();
        if (memo) {
            Object[] key = new Object[3 + 2 * entries.size()];
            key[0] = sidebar;
            key[1] = title;
            key[2] = language;
            int k = 3;
            for (PlayerScoreEntry entry : entries) {
                key[k++] = entry.owner();
                key[k++] = entry.display();
            }
            sidebarKey = key;
            sidebarText = text;
        }
        return text;
    }
}
