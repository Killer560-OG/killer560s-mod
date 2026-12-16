package com.killer560.hub.inventorysearch;

import com.killer560.hub.util.SlotHighlights;
import com.killer560.hub.util.SlotStyles;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.itembrowser.ItemBrowserConfig;
import com.killer560.hub.storageoverlay.StoragePages;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.Locale;

/**
 * Real inventory item search + highlight over any {@link AbstractContainerScreen} (inventory, chests, storage,
 * Auction House, Bazaar...): Ctrl+F toggles typing a query, and every slot whose item name (or lore, if enabled)
 * contains it is highlighted. A client-side visual aid only; it never touches, moves or clicks an item.
 * <p>
 * The bar is also a calculator: a query that parses as a sum shows " = result" after it (see
 * {@link SearchCalculator}). A sum highlights nothing.
 * <p>
 * A match is a full fill of the slot in the highlight color, drawn behind the item by
 * {@code InventorySearchSlotMixin} inside the slot's own draw, so it sits under the tooltip.
 * <p>
 * The bar always sits at the bottom middle, also when the Item Browser is on (it filters by this same bar and has
 * no box of its own), at one fixed spot and width on every screen; every menu lays out around it (see
 * {@link #barRect}, {@link #reservedRect}). A click into the bar focuses it ({@link #onScreenInit}), Ctrl+Backspace
 * works as in any text box, and {@link #renderOverlayHighlight} handles the Storage Overlay's remapped slots.
 */
public final class InventorySearchFeature {

    /** How long a Storage Overlay grid highlight (see {@link #renderOverlayHighlight}) stays armed; matches
     *  Storage Item Search's pulse. */
    private static final long OVERLAY_HIGHLIGHT_DURATION_MS = 4000L;

    private static final StringBuilder QUERY = new StringBuilder();
    /** Ctrl+A: the whole query is selected; the next typed character or paste replaces it, Backspace clears it. */
    private static boolean selectedAll = false;
    private static boolean listening = false;
    /** When typing last started: vanilla's EditBox blinks its caret from the moment it is focused (300 ms a phase). */
    private static long listenSince = 0L;

    /** Whether the blinking caret is in its drawn phase (listening, on-phase of vanilla's 300 ms blink). Public for the testkit. */
    public static boolean caretOn() {
        return listening && (net.minecraft.util.Util.getMillis() - listenSince) / 300L % 2L == 0L;
    }

    /** Screen bounds of the floating search box from the last render (null when not drawn), for click-to-focus. */
    private static int[] lastBoxBounds = null;

    /** The query/key last pushed into the Storage Overlay grid's single-slot highlight, so it re-arms only when the
     *  match changes (see {@link #renderOverlayHighlight}). */
    private static String lastOverlayQuery = null;
    private static String lastOverlayKey = null;

    private InventorySearchFeature() {
    }

    /** @return the live search query, shared with {@link com.killer560.hub.itembrowser.ItemBrowserFeature} so one
     *  query drives both the inventory highlight and the panel's item filter. */
    public static String getQuery() {
        return queryNow();
    }

    public static boolean isListening() {
        return listening;
    }

    /** Starts (or stops) typing without the Ctrl+F chord: a left click on either search box focuses it, same shared
     *  state Ctrl+F toggles. */
    public static void setListening(boolean value) {
        if (value && !listening) {
            listenSince = net.minecraft.util.Util.getMillis();
        }
        listening = value;
        // 26.3 (SDL3) delivers typed characters only while text input is started, which vanilla does for a focused
        // EditBox only; without this a click lit the bar and nothing typed reached it.
        com.killer560.hub.compat.McInput.textInput(QUERY, value);
    }

    /** Ctrl+F/typing is shared with {@link com.killer560.hub.itembrowser.ItemBrowserFeature}'s panel filter, so it
     *  works whenever EITHER feature is on. */
    private static boolean anyConsumerEnabled() {
        return InventorySearchConfig.getInstance().isEnabled() || ItemBrowserConfig.getInstance().isEnabled();
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register(InventorySearchFeature::onScreenInit);
    }

    private static void onScreenInit(Minecraft client, Screen screen, int width, int height) {
        if (!(screen instanceof AbstractContainerScreen<?> containerScreen)) {
            return;
        }
        setListening(false);
        selectedAll = false; // a Ctrl+A left over from the last screen would make the next typed character wipe the query
        lastMatchQuery = null;
        lastBoxBounds = null;
        lastOverlayQuery = null;
        lastOverlayKey = null;

        ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> {
            if (!anyConsumerEnabled()) {
                return true;
            }
            if (event.key() == InputConstants.KEY_F && event.hasControlDown()) {
                setListening(!listening);
                return false;
            }
            if (!listening) {
                return true;
            }
            if (event.key() == InputConstants.KEY_RETURN) {
                commitQuery();
                return false;
            }
            if (event.key() == InputConstants.KEY_ESCAPE) {
                setListening(false);
                return false;
            }
            if (event.hasControlDown() && event.key() == InputConstants.KEY_A) {
                selectedAll = QUERY.length() > 0;
                return false;
            }
            if (event.hasControlDown() && (event.key() == InputConstants.KEY_C || event.key() == InputConstants.KEY_X)) {
                if (QUERY.length() > 0) {
                    net.minecraft.client.Minecraft.getInstance().keyboardHandler.setClipboard(QUERY.toString());
                    if (event.key() == InputConstants.KEY_X) {
                        QUERY.setLength(0);
                        selectedAll = false;
                    }
                }
                return false;
            }
            if (event.hasControlDown() && event.key() == InputConstants.KEY_V) {
                String clip = net.minecraft.client.Minecraft.getInstance().keyboardHandler.getClipboard();
                if (clip != null) {
                    if (selectedAll) {
                        QUERY.setLength(0);
                        selectedAll = false;
                    }
                    QUERY.append(clip.replaceAll("[\\r\\n]", ""));
                }
                return false;
            }
            if (event.key() == InputConstants.KEY_BACKSPACE) {
                if (selectedAll) {
                    QUERY.setLength(0);
                    selectedAll = false;
                } else if (event.hasControlDown()) {
                    deletePreviousWord();
                } else if (QUERY.length() > 0) {
                    QUERY.deleteCharAt(QUERY.length() - 1);
                }
                return false;
            }
            // Swallow every other key while typing so real inventory shortcuts (hotbar swap, drop,
            // etc.) never fire from what's meant to be search text.
            return false;
        });

        ScreenKeyboardEvents.allowCharType(screen).register((s, event) -> {
            if (!anyConsumerEnabled() || !listening) {
                return true;
            }
            if (selectedAll) {
                // Typing over a select-all replaces the whole query, the way any text box does.
                QUERY.setLength(0);
                selectedAll = false;
            }
            QUERY.append(event.codepointAsString());
            return false;
        });

        // A left click inside whichever search box is on screen starts typing; the click is claimed only inside
        // the box, so other inventory clicks are untouched.
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
            if (!anyConsumerEnabled() || com.killer560.hub.compat.McInput.button(event) != 0 || lastBoxBounds == null) {
                return true;
            }
            if (inside(lastBoxBounds, event.x(), event.y())) {
                setListening(true);
                return false;
            }
            return true;
        });

        ScreenEvents.remove(screen).register(s -> setListening(false)); // closed while typing: keybinds work again
        com.killer560.hub.gui.BelowTooltip.register(screen, (s, graphics, mouseX, mouseY, partialTick) ->
                render(containerScreen, graphics));
    }

    /** Enter in the bar: typing stops, and a sum in the bar is replaced by its answer as plain digits; anything
     *  else is left as it is. Public for the testkit. */
    public static void commitQuery() {
        setListening(false);
        String answer = SearchCalculator.answerFor(QUERY.toString());
        if (answer != null) {
            QUERY.setLength(0);
            QUERY.append(answer);
        }
    }

    /** Standard Ctrl+Backspace: deletes back through any trailing spaces, then the word behind them. */
    private static void deletePreviousWord() {
        int end = QUERY.length();
        int i = end;
        while (i > 0 && QUERY.charAt(i - 1) == ' ') {
            i--;
        }
        while (i > 0 && QUERY.charAt(i - 1) != ' ') {
            i--;
        }
        QUERY.delete(i, end);
    }

    /** Per-slot match cache for {@link #drawSlotHighlight}: the query it was built for and stack -> matched. Identity
     *  keyed, so a slot whose stack object is replaced is simply asked again. Cleared when the query changes. */
    private static String lastMatchQuery = null;
    private static boolean lastMatchIgnoreCase = true;
    private static boolean lastMatchLore = true;
    private static final java.util.Map<ItemStack, Boolean> MATCH_CACHE = new java.util.IdentityHashMap<>();

    // QUERY as a String and its calculator answer, rebuilt only when the text changes: highlightQuery() runs once
    // per drawn slot per frame and barText() once per frame. SearchCalculator.resultFor is pure, so keying on the
    // text is exact.
    private static String queryText = "";
    private static String calcFor = null;
    private static String calcResult = null;

    /** The live query, the same String object for as long as its text is unchanged. */
    private static String queryNow() {
        if (!queryText.contentEquals(QUERY)) {
            queryText = QUERY.toString();
        }
        return queryText;
    }

    /** {@link SearchCalculator#resultFor} of the live query, worked out once per distinct query. */
    private static String calcResultNow(String query) {
        if (query != calcFor) {
            calcResult = SearchCalculator.resultFor(query);
            calcFor = query;
        }
        return calcResult;
    }

    /** The live query when it should highlight slots (feature on, not blank, not a sum), else null. */
    private static String highlightQuery() {
        if (!InventorySearchConfig.getInstance().isEnabled()) {
            return null;
        }
        String query = queryNow();
        return query.isBlank() || calcResultNow(query) != null ? null : query;
    }

    /**
     * Called from {@code InventorySearchSlotMixin} just before vanilla draws a slot's item, so a match gets a full
     * fill of the highlight color behind the item and under any tooltip. Slot-local coordinates (extractContents
     * has already translated by leftPos/topPos). Public for the testkit.
     */
    public static void drawSlotHighlight(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen, Slot slot) {
        if ((com.killer560.hub.modules.Modules.installed("trading") && com.killer560.hub.bazaar.BazaarReskin.isHiding(screen)) || (com.killer560.hub.modules.Modules.installed("trading") && com.killer560.hub.auction.ah.AhReskin.isHiding(screen))) {
            return;
        }
        if (!slotMatches(slot.getItem()) || !SlotHighlights.claim(SlotHighlights.Layer.INVENTORY_SEARCH, slot)) {
            return;
        }
        int color = InventorySearchConfig.getInstance().getHighlightColor();
        if (SlotStyles.fills(SlotHighlights.Layer.INVENTORY_SEARCH)) {
            graphics.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, com.killer560.hub.util.HighlightPulse.fill(0xFF000000 | color));
        }
        if (SlotStyles.outlines(SlotHighlights.Layer.INVENTORY_SEARCH)) {
            SlotStyles.ring(graphics, slot.x, slot.y, 0xFF000000 | color);
        }
    }

    /** @return whether {@code stack} is highlighted by the live query right now. Public for the testkit. */
    public static boolean slotMatches(ItemStack stack) {
        String query = highlightQuery();
        if (query == null || stack == null || stack.isEmpty()) {
            return false;
        }
        InventorySearchConfig cfg = InventorySearchConfig.getInstance();
        // The cached answers also depend on the two match options, so flipping either drops them.
        if (!query.equals(lastMatchQuery) || cfg.isIgnoreCase() != lastMatchIgnoreCase
                || cfg.isSearchLore() != lastMatchLore) {
            lastMatchQuery = query;
            lastMatchIgnoreCase = cfg.isIgnoreCase();
            lastMatchLore = cfg.isSearchLore();
            MATCH_CACHE.clear();
        }
        if (MATCH_CACHE.size() > 4096) {
            MATCH_CACHE.clear();
        }
        return MATCH_CACHE.computeIfAbsent(stack, st -> matches(st, query, cfg));
    }

    /** The text shown in the bar: the query, plus " = result" in green when it is a sum. Public for the testkit. */
    public static String barText() {
        String query = queryNow();
        if (query.isEmpty()) {
            return "\u00a78Ctrl+F or click to search...";
        }
        String result = calcResultNow(query);
        if (result == null) {
            return query;
        }
        if (query != barFor) {
            barText = query + " \u00a77= \u00a7a" + result;
            barFor = query;
        }
        return barText;
    }

    private static String barFor = null;
    private static String barText = null;

    /** The bar's width and height in its own units, before the Box Scale setting. One fixed width: a long query shows its end. */
    public static final int BAR_W = 160;
    public static final int BAR_H = 16;
    /** Room kept between the bar and anything laid out around it. */
    public static final int GAP = 3;
    /** The hotbar, XP bar and two rows of hearts / armor / food at the bottom middle, which the bar sits just above. */
    private static final int HOTBAR_ZONE = 60;
    /** The lowest bar top that still leaves a double chest's slots (rows 18..213 of its 222) room above it. */
    private static final int MIN_NORMAL_Y = 213 - 18 + 2 + GAP;

    /**
     * The bar's {x, y, w, h} on a screen of this GUI size: the SAME spot on every screen, bottom middle just above the
     * hotbar / XP / hearts. Only a window too short for a double chest above it (under about 280 GUI units) puts it at
     * the very bottom over the hotbar; only a window narrower than the bar narrows it.
     */
    public static int[] barRect(int screenW, int screenH) {
        float scale = InventorySearchConfig.getInstance().getBoxScale();
        int w = Math.min(Math.round(BAR_W * scale), Math.max(20, screenW - 4));
        int h = Math.round(BAR_H * scale);
        int y = screenH - HOTBAR_ZONE - GAP - h;
        if (y < MIN_NORMAL_Y) {
            y = screenH - 2 - h;
        }
        return new int[]{(screenW - w) / 2, y, w, h};
    }

    /** Whether the bar is drawn on {@code screen}: a container screen, Inventory Search or the Item Browser on, and no
     *  reskin that replaces the whole menu with its own (Bazaar, Auction House, Spirit Leap, Terminal Custom GUI). */
    public static boolean shownOn(Screen screen) {
        if (!(screen instanceof AbstractContainerScreen<?>)) {
            return false;
        }
        if (!InventorySearchConfig.getInstance().isEnabled() && !ItemBrowserConfig.getInstance().isEnabled()) {
            return false;
        }
        return !(com.killer560.hub.modules.Modules.installed("trading") && com.killer560.hub.bazaar.BazaarReskin.isHiding(screen))
                && !(com.killer560.hub.modules.Modules.installed("trading") && com.killer560.hub.auction.ah.AhReskin.isHiding(screen))
                && !(com.killer560.hub.modules.Modules.installed("leapmenu")
                && com.killer560.hub.spiritleap.SpiritLeapOverlayFeature.isHiding(screen))
                && !com.killer560.hub.terminals.TerminalSolverFeature.isCustomGuiActive();
    }

    /** The strip every menu the mod lays out keeps clear of on {@code screen}: the bar plus {@link #GAP} all round, as
     *  {x0, y0, x1, y1}; null when the bar is not drawn there. */
    public static int[] reservedRect(Screen screen) {
        if (screen == null || !shownOn(screen)) {
            return null;
        }
        int[] r = barRect(screen.width, screen.height);
        return new int[]{r[0] - GAP, r[1] - GAP, r[0] + r[2] + GAP, r[1] + r[3] + GAP};
    }

    /** {@code y} for a w x h panel at x,y on {@code screen}, moved up just enough to clear the bar's strip when it would
     *  reach it (never above 0). Panels beside the bar keep their y. */
    public static double keepAbove(Screen screen, double x, double y, double w, double h) {
        int[] r = reservedRect(screen);
        return r == null || !(x < r[2] && r[0] < x + w && y < r[3] && r[1] < y + h) ? y : Math.max(0, r[1] - h);
    }

    /**
     * Moves a vanilla menu up at init when it would reach the bar's strip (a double chest at a big GUI scale): the whole
     * panel above the strip when there is room, else as far as keeps every slot above it with the first row still on
     * screen (the title and top border may go off the top). Menus a reskin covers entirely are left alone.
     */
    public static void shiftClearOfBar(AbstractContainerScreen<?> screen) {
        try {
            int[] r = reservedRect(screen);
            if (r == null || !backgroundFollowsTop(screen)
                    || com.killer560.hub.containercover.ContainerCover.coversAll(screen)) {
                return;
            }
            var geo = (com.killer560.hub.inventorytheme.mixin.InventoryThemeGeometryAccessor) screen;
            int left = geo.killer560smod$getLeftPos();
            int top = geo.killer560smod$getTopPos();
            int imageW = geo.killer560smod$getImageWidth();
            int imageH = geo.killer560smod$getImageHeight();
            if (left >= r[2] || left + imageW <= r[0] || top + imageH <= r[1]) {
                return;
            }
            int slotTop = Integer.MAX_VALUE;
            int slotBottom = Integer.MIN_VALUE;
            for (Slot slot : screen.getMenu().slots) {
                slotTop = Math.min(slotTop, slot.y);
                slotBottom = Math.max(slotBottom, slot.y + 16);
            }
            int newTop = r[1] - imageH;
            if (slotTop != Integer.MAX_VALUE && newTop + slotTop < 2) {
                newTop = Math.max(2 - slotTop, r[1] - slotBottom);
            }
            if (newTop < top) {
                ((com.killer560.hub.inventorysearch.mixin.ContainerScreenPositionAccessor) screen).killer560smod$setTopPos(newTop);
            }
        } catch (RuntimeException e) {
            // never let a layout nicety break opening a menu
        }
    }

    /** Whether {@code screen}'s background is drawn at {@code topPos} - so moving {@code topPos} moves the whole menu.
     *  These read {@code topPos} in {@code extractBackground}; a chest re-centers from {@code height} and is
     *  answered by {@code InventorySearchChestBackgroundMixin}. Other menus (hopper, dispenser...) are short enough
     *  not to need it, so they are never moved. */
    private static boolean backgroundFollowsTop(AbstractContainerScreen<?> screen) {
        return screen instanceof net.minecraft.client.gui.screens.inventory.ContainerScreen
                || screen instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen
                || screen instanceof net.minecraft.client.gui.screens.inventory.AbstractFurnaceScreen<?>
                || screen instanceof net.minecraft.client.gui.screens.inventory.ItemCombinerScreen<?>
                || screen instanceof net.minecraft.client.gui.screens.inventory.CartographyTableScreen
                || screen instanceof net.minecraft.client.gui.screens.inventory.LoomScreen
                || screen instanceof net.minecraft.client.gui.screens.inventory.StonecutterScreen;
    }

    /** The {@code height} a chest's {@code extractBackground} centers its texture with: the real one, or - for a chest
     *  {@link #shiftClearOfBar} moved up - the one whose centering gives the moved {@code topPos}. */
    public static int backgroundHeight(AbstractContainerScreen<?> screen, int height) {
        try {
            var geo = (com.killer560.hub.inventorytheme.mixin.InventoryThemeGeometryAccessor) screen;
            int top = geo.killer560smod$getTopPos();
            int imageH = geo.killer560smod$getImageHeight();
            return (height - imageH) / 2 == top ? height : 2 * top + imageH;
        } catch (RuntimeException e) {
            return height;
        }
    }

    private static void render(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics) {
        if (!shownOn(screen)) {
            lastBoxBounds = null;
            return;
        }

        // One bar, one fixed spot, whichever of the two features is on (the Item Browser filters by it too).
        InventorySearchConfig cfg = InventorySearchConfig.getInstance();
        float scale = cfg.getBoxScale();
        int[] rect = barRect(screen.width, screen.height);
        int screenX = rect[0];
        int screenY = rect[1];
        int boxWidth = Math.max(1, Math.round(rect[2] / scale));
        int boxHeight = BAR_H;
        String display = barText();
        var barFont = Minecraft.getInstance().font;
        int room = boxWidth - 8 - (listening ? 6 : 0); // a focused bar leaves room for the "_" caret
        if (listening && QUERY.isEmpty()) {
            display = ""; // the placeholder gives way to the caret
        } else if (barFont.width(display) > room) {
            if (QUERY.isEmpty()) {
                display = barFont.width("Ctrl+F to search...") <= boxWidth - 8 ? "§8Ctrl+F to search..." : "§8Search...";
            } else {
                display = barFont.plainSubstrByWidth(display, room, true); // the end of what is typed
            }
        }
        lastBoxBounds = new int[]{screenX, screenY, rect[2], rect[3]};
        com.killer560.hub.containercover.ContainerCover.coverRect(screen, "inventorysearch.bar", screenX, screenY,
                screenX + lastBoxBounds[2], screenY + lastBoxBounds[3]);

        graphics.pose().pushMatrix();
        try {
            graphics.pose().translate(screenX, screenY);
            graphics.pose().scale(scale, scale);
            graphics.fill(0, 0, boxWidth, boxHeight, 0xCC0D0D0D);
            graphics.outline(0, 0, boxWidth, boxHeight, listening ? ThemeAccent.accent(0xFFCC6600) : ThemeAccent.dim(0xFF553311));
            if (selectedAll && !QUERY.isEmpty()) {
                // Ctrl+A: the query shows as selected (a blue block behind it, as in any text box).
                int selectedWidth = Math.min(boxWidth - 8, Minecraft.getInstance().font.width(QUERY.toString()));
                graphics.fill(3, 3, 5 + selectedWidth, 13, 0xFF3366CC);
            }
            // the bar's text keeps its visual order between frames (the same sequence vanilla computes, hud/HudTextCache);
            // clipped to the box, which a long query's text could otherwise run past
            graphics.enableScissor(0, 0, boxWidth, boxHeight); // local units: enableScissor applies the pose (javap)
            try {
                graphics.text(Minecraft.getInstance().font, com.killer560.hub.hud.HudTextCache.visualOrder(display), 4, 4,
                        0xFFFFFFFF, false);
                if (caretOn() && (calcResultNow(queryNow()) == null || QUERY.isEmpty())) {
                    graphics.text(Minecraft.getInstance().font, "_", 4 + barFont.width(display), 4, 0xFFFFFFFF, false);
                }
            } finally {
                graphics.disableScissor();
            }
        } finally {
            graphics.pose().popMatrix();
        }

        String query = highlightQuery();
        if (query == null) {
            lastOverlayQuery = null;
            lastOverlayKey = null;
            return;
        }

        String title = screen.getTitle().getString();
        // With the Storage Overlay on, every real slot of a tracked Ender Chest page/Backpack is hidden and redrawn
        // in the overlay's own grid, so the per-slot fill never draws there; use the overlay's highlightItem
        // (the hook Storage Item Search uses) instead.
        boolean overlayHiding = StoragePages.overlayHides(title);
        String overlayKey = overlayHiding ? StoragePages.storageKeyForTitle(title) : null;
        if (overlayHiding && overlayKey != null) {
            renderOverlayHighlight(screen, overlayKey, query, cfg);
        } else {
            lastOverlayQuery = null;
            lastOverlayKey = null;
        }
    }

    /** Points the Storage Overlay grid at the first match inside the open tracked page (container slots 9..N,
     *  matching {@code StoragePages.captureIfChanged}'s range) only when the query changes: each
     *  {@code highlightItem} re-arms a scroll-to-it that would fight manual scrolling.
     * <p>
     * Limits: {@code highlightItem} tracks one slot, so with several matches only the first is pointed at, and the
     * overlay's relocated Inventory panel has no public highlight hook, so its matches are not covered. */
    private static void renderOverlayHighlight(AbstractContainerScreen<?> screen, String overlayKey, String query,
                                                InventorySearchConfig cfg) {
        if (query.equals(lastOverlayQuery) && overlayKey.equals(lastOverlayKey)) {
            return;
        }
        lastOverlayQuery = query;
        lastOverlayKey = overlayKey;

        var slots = screen.getMenu().slots;
        int containerSlotCount = Math.max(0, slots.size() - 36);
        slots.stream().filter(slot -> slot.index >= 9 && slot.index < containerSlotCount && !slot.getItem().isEmpty()
                && matches(slot.getItem(), query, cfg)).findFirst()
                .ifPresent(slot -> StoragePages.overlay().highlightItem(overlayKey, slot.index - 9, OVERLAY_HIGHLIGHT_DURATION_MS));
    }

    private static boolean matches(ItemStack stack, String query, InventorySearchConfig cfg) {
        String needle = cfg.isIgnoreCase() ? query.toLowerCase(Locale.ROOT) : query;

        String name = stack.getHoverName().getString();
        if ((cfg.isIgnoreCase() ? name.toLowerCase(Locale.ROOT) : name).contains(needle)) {
            return true;
        }

        if (!cfg.isSearchLore()) {
            return false;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null) {
            return false;
        }
        return lore.lines().stream().map(Component::getString)
                .anyMatch(text -> (cfg.isIgnoreCase() ? text.toLowerCase(Locale.ROOT) : text).contains(needle));
    }

    private static boolean inside(int[] rect, double x, double y) {
        return x >= rect[0] && x < rect[0] + rect[2] && y >= rect[1] && y < rect[1] + rect[3];
    }
}
