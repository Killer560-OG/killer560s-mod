package com.killer560.hub.itembrowser;

import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.inventorysearch.InventorySearchFeature;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Item browser panel: a persistent, searchable grid of every Skyblock item on the side of any
 * {@link AbstractContainerScreen}, filtered by the same query as {@link InventorySearchFeature} (and its Ctrl+F toggle).
 * Item data and icons come from {@link SkyblockItemRepository} (Hypixel's public {@code /v2/resources/skyblock/items}) and
 * {@link SkyblockItemStackFactory}.
 * <p>
 * The grid always fills the available screen height ({@link #layout}); the whole panel is drawn through one pose transform
 * (the scale slider), so fills and icons are in LOCAL (pre-scale) pixels. Hovering shows the item's tooltip
 * ({@link #buildTooltipLines}, lore from {@link NeuItemData}); a left click opens {@link ItemCraftView}. The panel has no
 * search box of its own: it filters by Inventory Search's bar. It is drawn inside the container's own render pass
 * ({@code ItemBrowserRenderMixin}, {@code ItemBrowserRecipeBookRenderMixin}) so its tooltip lands before the deferred
 * tooltip pass. Every minion's tiers collapse into one cell that opens a tier picker ({@link ItemCraftView#openTiers}).
 * <p>
 * {@link #filteredItemsCached} re-filters the ~5,655 item catalog only when the query, the catalog reference or the sort
 * mode changes.
 */
public final class ItemBrowserFeature {

    private static final int CELL_SIZE = 18;
    /** Space above the grid. */
    private static final int HEADER_HEIGHT = 4;
    /** The sort button's row, reserved below the item grid like HEADER_HEIGHT above it. */
    private static final int FOOTER_HEIGHT = 20;
    private static final int PADDING = 4;
    /** Real screen-space margins the panel's full-height box is measured between. */
    private static final int TOP_MARGIN = 20;
    private static final int BOTTOM_MARGIN = 10;
    private static final int SIDE_MARGIN = 10;

    private static int scrollOffset = 0;
    /** The grid's bar, drawn in the panel's local space (row-major only; column-major scrolls sideways, see {@link #drawBar}). */
    private static final com.killer560.hub.gui.DragScrollbar BAR = new com.killer560.hub.gui.DragScrollbar(3);

    private static void applyBar(PanelLayout layout, ItemBrowserConfig cfg) {
        int step = cfg.isHorizontal() ? layout.columns() : layout.rows();
        int maxOffset = Math.max(0, filteredItemsCached().size() - layout.columns() * layout.rows());
        scrollOffset = Math.max(0, Math.min(maxOffset, BAR.value() * step));
    }

    /** The bar's rows are scroll steps: {@code step} items each. Vertical bar when the grid scrolls down; else a thin thumb under the grid. */
    private static void drawBar(GuiGraphicsExtractor graphics, ItemBrowserConfig cfg, PanelLayout layout, int total, double mx, double my,
            int localWidth) {
        int step = cfg.isHorizontal() ? layout.columns() : layout.rows();
        int perPage = layout.columns() * layout.rows();
        int units = (total + step - 1) / step;
        int visible = perPage / step;
        BAR.frame((int) mx, (int) my);
        if (cfg.isHorizontal()) {
            BAR.draw(graphics, 0, localWidth - 1, HEADER_HEIGHT, layout.rows() * CELL_SIZE, scrollOffset / step, units, visible);
        } else if (units > visible) {
            int w = layout.columns() * CELL_SIZE;
            int th = Math.max(8, w * visible / units);
            int tx = PADDING + (w - th) * (scrollOffset / step) / (units - visible);
            int y = HEADER_HEIGHT + layout.rows() * CELL_SIZE;
            graphics.fill(PADDING, y, PADDING + w, y + 2, 0x60000000);
            graphics.fill(tx, y, tx + th, y + 2, ThemeAccent.accent(0xFFCC6600));
        }
    }

    /** Cache for {@link #filteredItemsCached} - see the class doc's per-frame-cost note. */
    private static String cachedQuery = null;
    private static List<SkyblockItemEntry> cachedSourceRef = null;
    private static ItemBrowserConfig.SortMode cachedSortMode = null;
    private static long cachedPriceStamp = 0L;
    private static List<SkyblockItemEntry> cachedFiltered = List.of();

    /** Minion tier id: {@code BLAZE_GENERATOR_7} -> base {@code BLAZE}, tier 7. */
    private static final java.util.regex.Pattern MINION_ID = java.util.regex.Pattern.compile("^([A-Z0-9_]{1,40})_GENERATOR_(\\d{1,2})$");
    /** Every catalog minion's tiers, lowest first, keyed by base id - rebuilt with the catalog reference. */
    private static java.util.Map<String, List<SkyblockItemEntry>> minionGroups = java.util.Map.of();
    private static List<SkyblockItemEntry> minionGroupsSource = null;

    private ItemBrowserFeature() {
    }

    private record PanelLayout(int screenX, int screenY, int screenW, int screenH, int rows, int columns, float scale) {
    }

    public static void register() {
        com.killer560.hub.rngmeter.HypixelMarketPrices.FEED.neededBy("Item Browser",
                () -> ItemBrowserConfig.getInstance().isEnabled());
        ScreenEvents.AFTER_INIT.register(ItemBrowserFeature::onScreenInit);
    }

    private static void onScreenInit(Minecraft client, Screen screen, int width, int height) {
        if (!(screen instanceof AbstractContainerScreen<?> containerScreen)) {
            return;
        }
        scrollOffset = 0;
        ItemCraftView.close();

        ScreenMouseEvents.allowMouseScroll(screen).register((s, mouseX, mouseY, scrollX, scrollY) -> {
            if (ItemCraftView.isOpen()) {
                // Never let a scroll pass through the craft/obtain popup onto the grid behind it.
                return false;
            }
            ItemBrowserConfig cfg = ItemBrowserConfig.getInstance();
            if (!cfg.isEnabled() || !showsOn(containerScreen, cfg)) {
                return true;
            }
            PanelLayout layout = layout(containerScreen, cfg);
            if (!inside(layout.screenX(), layout.screenY(), layout.screenW(), layout.screenH(), mouseX, mouseY)) {
                return true;
            }
            int perPage = layout.columns() * layout.rows();
            int maxOffset = Math.max(0, filteredItemsCached().size() - perPage);
            int step = cfg.isHorizontal() ? layout.columns() : layout.rows();
            int direction = scrollY > 0 ? -1 : 1;
            scrollOffset = Math.max(0, Math.min(maxOffset, scrollOffset + direction * step));
            return false;
        });

        ScreenMouseEvents.allowMouseDrag(screen).register((s, event, dx, dy) -> {
            ItemBrowserConfig cfg = ItemBrowserConfig.getInstance();
            if (!BAR.dragging() || ItemCraftView.isOpen() || !cfg.isEnabled() || !showsOn(containerScreen, cfg)) {
                return true;
            }
            PanelLayout layout = layout(containerScreen, cfg);
            BAR.drag((event.y() - layout.screenY()) / layout.scale());
            applyBar(layout, cfg);
            return false;
        });
        ScreenMouseEvents.allowMouseRelease(screen).register((s, event) -> !BAR.release());

        ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
            if (ItemCraftView.isOpen()) {
                ItemCraftView.handleClick(event.x(), event.y(), com.killer560.hub.compat.McInput.button(event));
                return false;
            }
            ItemBrowserConfig cfg = ItemBrowserConfig.getInstance();
            int button = com.killer560.hub.compat.McInput.button(event);
            // The sort button (right at the panel's bottom) responds to both buttons: left cycles the mode forward, right
            // goes back one. Everything else in the panel stays left-click only.
            if (!cfg.isEnabled() || !showsOn(containerScreen, cfg) || (button != 0 && button != 1)) {
                return true;
            }
            PanelLayout layout = layout(containerScreen, cfg);
            if (!inside(layout.screenX(), layout.screenY(), layout.screenW(), layout.screenH(), event.x(), event.y())) {
                return true;
            }
            double localY = (event.y() - layout.screenY()) / layout.scale();
            if (button == 0 && BAR.press((event.x() - layout.screenX()) / layout.scale(), localY)) {
                applyBar(layout, cfg);
                return false;
            }
            if (localY >= footerLocalY(layout)) {
                cfg.setSortMode(button == 1 ? cfg.getSortMode().previous() : cfg.getSortMode().next());
                cfg.save();
                return false;
            }
            if (button != 0) {
                return true; // right-click anywhere else in the panel is a no-op, same as before
            }
            SkyblockItemEntry clicked = entryAt(layout, cfg, event.x(), event.y());
            if (clicked != null) {
                List<SkyblockItemEntry> tiers = minionTiers(clicked);
                if (tiers.size() > 1) {
                    ItemCraftView.openTiers(tiers);
                } else {
                    ItemCraftView.open(clicked);
                }
            }
            // Either way the click landed inside the panel - never let it fall through onto a real slot underneath.
            return false;
        });

        ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> {
            if (ItemCraftView.isOpen() && event.key() == InputConstants.KEY_ESCAPE) {
                ItemCraftView.close();
                return false;
            }
            return true;
        });
    }

    /** Called from {@code ItemBrowserRenderMixin} at the TAIL of the container's {@code extractRenderState}, so the
     *  panel's {@code setTooltipForNextFrame} lands in this frame's tooltip pass. */
    public static void renderFromMixin(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        render(screen, graphics, mouseX, mouseY);
    }

    /** With "Only In Inventory" on (the default), the panel is drawn and clickable only on the player's own inventory
     *  screen. */
    private static boolean showsOn(AbstractContainerScreen<?> screen, ItemBrowserConfig cfg) {
        return !cfg.isInventoryOnly() || screen instanceof InventoryScreen;
    }

    /** @return true when the vanilla slot tooltip should be skipped this frame (the craft popup covers the menu). */
    public static boolean suppressVanillaTooltip() {
        return ItemCraftView.isOpen() && ItemBrowserConfig.getInstance().isEnabled();
    }

    /** Re-filters (and re-sorts) the catalog only when the query text, the catalog reference (replaced by a background
     *  {@link SkyblockItemRepository#refreshAsync}) or the sort mode changed. */
    private static List<SkyblockItemEntry> filteredItemsCached() {
        String query = InventorySearchFeature.getQuery();
        List<SkyblockItemEntry> all = SkyblockItemRepository.getItems();
        ItemBrowserConfig.SortMode sortMode = ItemBrowserConfig.getInstance().getSortMode();
        // A value sort also depends on the prices, which arrive (and refresh) in the background after the panel first
        // opens; without the stamp it stayed in the no-price order until the query or mode next changed.
        boolean byValue = sortMode == ItemBrowserConfig.SortMode.VALUE_HIGH_LOW || sortMode == ItemBrowserConfig.SortMode.VALUE_LOW_HIGH;
        long stamp = byValue ? SkyblockItemValue.priceStamp() : 0L;
        if (query.equals(cachedQuery) && all == cachedSourceRef && sortMode == cachedSortMode && stamp == cachedPriceStamp) {
            return cachedFiltered;
        }
        cachedQuery = query;
        cachedSourceRef = all;
        cachedSortMode = sortMode;
        cachedPriceStamp = stamp;
        String needle = query.toLowerCase(Locale.ROOT);
        List<SkyblockItemEntry> filtered = query.isBlank() || com.killer560.hub.inventorysearch.SearchCalculator.resultFor(query) != null
                ? new ArrayList<>(all)
                : all.stream().filter(item -> item.name().toLowerCase(Locale.ROOT).contains(needle)).collect(Collectors.toList());
        filtered = collapseMinions(filtered, all);
        sort(filtered, sortMode);
        cachedFiltered = filtered;
        return cachedFiltered;
    }

    /** One cell per minion: every tier that passed the filter is replaced by the minion's lowest tier, once.
     *  Public for the testkit. */
    public static List<SkyblockItemEntry> collapseMinions(List<SkyblockItemEntry> filtered, List<SkyblockItemEntry> catalog) {
        ensureMinionGroups(catalog);
        List<SkyblockItemEntry> out = new ArrayList<>(filtered.size());
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (SkyblockItemEntry e : filtered) {
            java.util.regex.Matcher m = MINION_ID.matcher(e.id());
            if (!m.matches()) {
                out.add(e);
                continue;
            }
            List<SkyblockItemEntry> group = minionGroups.get(m.group(1));
            if (group == null || group.size() < 2) {
                out.add(e);
            } else if (seen.add(m.group(1))) {
                out.add(group.getFirst());
            }
        }
        return out;
    }

    private static void ensureMinionGroups(List<SkyblockItemEntry> catalog) {
        if (catalog == minionGroupsSource) {
            return;
        }
        java.util.Map<String, List<SkyblockItemEntry>> groups = new java.util.HashMap<>();
        for (SkyblockItemEntry e : catalog) {
            java.util.regex.Matcher m = MINION_ID.matcher(e.id());
            if (m.matches()) {
                groups.computeIfAbsent(m.group(1), k -> new ArrayList<>()).add(e);
            }
        }
        for (List<SkyblockItemEntry> g : groups.values()) {
            g.sort(java.util.Comparator.comparingInt(ItemBrowserFeature::minionTier));
        }
        minionGroups = groups;
        minionGroupsSource = catalog;
    }

    /** @return every tier of {@code entry}'s minion, lowest first, or just {@code entry} when it is not a minion. */
    public static List<SkyblockItemEntry> minionTiers(SkyblockItemEntry entry) {
        // Asked per grid cell per frame (the tier-stack corner mark): kept per entry until the catalog list is replaced,
        // instead of a regex match and a group substring per cell per frame.
        List<SkyblockItemEntry> catalog = SkyblockItemRepository.getItems();
        if (catalog != tiersSource) {
            TIERS.clear();
            tiersSource = catalog;
        }
        List<SkyblockItemEntry> known = TIERS.get(entry);
        if (known != null) {
            return known;
        }
        List<SkyblockItemEntry> tiers;
        java.util.regex.Matcher m = MINION_ID.matcher(entry.id());
        if (!m.matches()) {
            tiers = List.of(entry);
        } else {
            ensureMinionGroups(catalog);
            List<SkyblockItemEntry> group = minionGroups.get(m.group(1));
            tiers = group == null || group.isEmpty() ? List.of(entry) : group;
        }
        if (TIERS.size() > 16384) {
            TIERS.clear();
        }
        TIERS.put(entry, tiers);
        return tiers;
    }

    private static final java.util.Map<SkyblockItemEntry, List<SkyblockItemEntry>> TIERS = new java.util.IdentityHashMap<>();
    private static List<SkyblockItemEntry> tiersSource;

    static int minionTier(SkyblockItemEntry entry) {
        java.util.regex.Matcher m = MINION_ID.matcher(entry.id());
        return m.matches() ? Integer.parseInt(m.group(2)) : 0;
    }

    /** "Blaze Minion VII" -> "Blaze Minion". */
    public static String minionBaseName(SkyblockItemEntry entry) {
        return MINION_TIER_SUFFIX.matcher(entry.name()).replaceFirst("");
    }

    // Compiled once: both are called per tier cell per frame while the minion tier list is open.
    private static final java.util.regex.Pattern MINION_TIER_SUFFIX = java.util.regex.Pattern.compile("\\s+[IVXLC]{1,8}$");
    private static final java.util.regex.Pattern MINION_TIER_LABEL = java.util.regex.Pattern.compile("\\s([IVXLC]{1,8})$");

    /** "Blaze Minion VII" -> "VII"; falls back to the id's tier number. */
    public static String minionTierLabel(SkyblockItemEntry entry) {
        java.util.regex.Matcher m = MINION_TIER_LABEL.matcher(entry.name());
        return m.find() ? m.group(1) : String.valueOf(minionTier(entry));
    }

    /** Sorts by {@link SkyblockItemValue} (the tooltip setting's source); an unpriced item sorts to the end of a value
     *  sort in either direction. */
    private static void sort(List<SkyblockItemEntry> filtered, ItemBrowserConfig.SortMode sortMode) {
        // The sort key is read once per entry, not inside the comparator.
        boolean byValue = sortMode == ItemBrowserConfig.SortMode.VALUE_HIGH_LOW || sortMode == ItemBrowserConfig.SortMode.VALUE_LOW_HIGH;
        List<Keyed> keyed = filtered.stream()
                .map(e -> new Keyed(e, byValue ? null : e.name().toLowerCase(Locale.ROOT), byValue ? SkyblockItemValue.getValue(e.id()) : null))
                .collect(Collectors.toCollection(ArrayList::new));
        java.util.Comparator<Keyed> byNameAz = java.util.Comparator.comparing(Keyed::lower);
        // Built separately (not one comparator plus .reversed()) so an unpriced item stays LAST in BOTH
        // directions - reversing a nullsLast comparator whole would flip it to sort first instead.
        switch (sortMode) {
            case AZ -> keyed.sort(byNameAz);
            case ZA -> keyed.sort(byNameAz.reversed());
            case VALUE_HIGH_LOW -> keyed.sort(java.util.Comparator.comparing(Keyed::value,
                    java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())));
            case VALUE_LOW_HIGH -> keyed.sort(java.util.Comparator.comparing(Keyed::value,
                    java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())));
        }
        for (int i = 0; i < keyed.size(); i++) {
            filtered.set(i, keyed.get(i).entry());
        }
    }

    private record Keyed(SkyblockItemEntry entry, String lower, Long value) {
    }

    /** Pure function of the screen size and current settings (no dependency on the previous frame), so
     *  the scroll/click handlers can call it directly instead of reading state cached from render. */
    private static PanelLayout layout(AbstractContainerScreen<?> screen, ItemBrowserConfig cfg) {
        float scale = cfg.getScale();
        int columns = cfg.getColumns();
        int localWidth = columns * CELL_SIZE + PADDING * 2;
        int screenW = Math.round(localWidth * scale);
        int screenX = switch (cfg.getAlign()) {
            case LEFT -> SIDE_MARGIN;
            case CENTER -> (screen.width - screenW) / 2;
            case RIGHT -> screen.width - screenW - SIDE_MARGIN;
        };
        // The panel ends above the Inventory Search bar's fixed bottom-middle spot when it reaches over it.
        int bottom = screen.height - BOTTOM_MARGIN;
        int[] bar = InventorySearchFeature.reservedRect(screen);
        if (bar != null && screenX < bar[2] && bar[0] < screenX + screenW) {
            bottom = Math.min(bottom, bar[1]);
        }
        int availableScreenHeight = Math.max(CELL_SIZE, bottom - TOP_MARGIN);
        int localAvailableHeight = (int) (availableScreenHeight / scale);
        int rows = Math.max(1, (localAvailableHeight - HEADER_HEIGHT - FOOTER_HEIGHT - PADDING * 2) / CELL_SIZE);
        int localHeight = HEADER_HEIGHT + rows * CELL_SIZE + PADDING * 2 + FOOTER_HEIGHT;
        int screenH = Math.round(localHeight * scale);
        return new PanelLayout(screenX, TOP_MARGIN, screenW, screenH, rows, columns, scale);
    }

    /** Maps a real cell (row, col) to the item index within the current page, honoring
     *  {@link ItemBrowserConfig#isHorizontal()} - see its own field doc for what row-major vs
     *  column-major actually looks like on screen. */
    private static int cellToLocalIndex(PanelLayout layout, ItemBrowserConfig cfg, int col, int row) {
        return cfg.isHorizontal() ? row * layout.columns() + col : col * layout.rows() + row;
    }

    /** The sort footer's text, short enough to stay inside the panel: a narrow panel drops "Sort: " and then cuts the label. */
    static String footerText(ItemBrowserConfig cfg, int room) {
        var font = Minecraft.getInstance().font;
        String full = "Sort: " + cfg.getSortMode().label();
        String text = font.width(full) <= room ? full
                : font.width(cfg.getSortMode().label()) <= room ? cfg.getSortMode().label()
                : font.plainSubstrByWidth(cfg.getSortMode().label(), Math.max(0, room));
        lastFooterText = text;
        return text;
    }

    /** The footer text drawn last frame (read by the testkit). */
    private static String lastFooterText = null;

    /** Local Y where the sort button's footer strip starts - right after the item grid, mirroring how
     *  {@link #HEADER_HEIGHT} reserves the search header above it. */
    private static int footerLocalY(PanelLayout layout) {
        return HEADER_HEIGHT + layout.rows() * CELL_SIZE + PADDING * 2;
    }

    private static SkyblockItemEntry entryAt(PanelLayout layout, ItemBrowserConfig cfg, double mouseX, double mouseY) {
        double localX = (mouseX - layout.screenX()) / layout.scale();
        double localY = (mouseY - layout.screenY()) / layout.scale();
        double gx = localX - PADDING;
        double gy = localY - HEADER_HEIGHT;
        if (gx < 0 || gy < 0) {
            return null;
        }
        int col = (int) (gx / CELL_SIZE);
        int row = (int) (gy / CELL_SIZE);
        if (col >= layout.columns() || row >= layout.rows()) {
            return null;
        }
        int itemIndex = scrollOffset + cellToLocalIndex(layout, cfg, col, row);
        List<SkyblockItemEntry> filtered = filteredItemsCached();
        return itemIndex >= 0 && itemIndex < filtered.size() ? filtered.get(itemIndex) : null;
    }

    private static void render(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        // The cheap setting check comes first: this runs at the tail of every container screen's frame, and with the
        // browser off (or on a chest with Only In Inventory) nothing else should be asked.
        ItemBrowserConfig cfg = ItemBrowserConfig.getInstance();
        if (!cfg.isEnabled() || !showsOn(screen, cfg)) {
            if (ItemCraftView.isOpen()) {
                ItemCraftView.close();
            }
            return;
        }
        if ((com.killer560.hub.modules.Modules.installed("trading") && com.killer560.hub.bazaar.BazaarReskin.isHiding(screen))
                || (com.killer560.hub.modules.Modules.installed("trading") && com.killer560.hub.auction.ah.AhReskin.isHiding(screen))) {
            return; // a reskinned Bazaar or Auction House menu covers the chest; nothing of this belongs on top of it
        }

        PanelLayout layout = layout(screen, cfg);
        List<SkyblockItemEntry> filtered = filteredItemsCached();
        int perPage = layout.columns() * layout.rows();
        int maxOffset = Math.max(0, filtered.size() - perPage);
        if (scrollOffset > maxOffset) {
            scrollOffset = maxOffset;
        }

        double localMouseX = (mouseX - layout.screenX()) / layout.scale();
        double localMouseY = (mouseY - layout.screenY()) / layout.scale();

        int localWidth = layout.columns() * CELL_SIZE + PADDING * 2;
        int localHeight = footerLocalY(layout) + FOOTER_HEIGHT;
        com.killer560.hub.containercover.ContainerCover.coverRect(screen, "itembrowser.panel", layout.screenX(), layout.screenY(),
                layout.screenX() + localWidth * layout.scale(), layout.screenY() + localHeight * layout.scale());

        graphics.pose().pushMatrix();
        SkyblockItemEntry hoveredEntry = null;
        try {
            graphics.pose().translate(layout.screenX(), layout.screenY());
            graphics.pose().scale(layout.scale(), layout.scale());

            com.killer560.hub.gui.OverlayPalette menu = com.killer560.hub.gui.OverlayThemes.of(com.killer560.hub.gui.OverlayThemes.ITEM_BROWSER);
            graphics.fill(0, 0, localWidth, localHeight, menu == null ? 0xCC0D0D0D : com.killer560.hub.gui.OverlayPalette.alpha(menu.panel(), 0xCC));
            graphics.outline(0, 0, localWidth, localHeight, menu == null ? ThemeAccent.dim(0xFF553311) : menu.border());

            int gridX = PADDING;
            int gridY = HEADER_HEIGHT;

            for (int i = 0; i < perPage; i++) {
                int itemIndex = scrollOffset + i;
                if (itemIndex >= filtered.size()) {
                    continue;
                }
                int col = cfg.isHorizontal() ? i % layout.columns() : i / layout.rows();
                int row = cfg.isHorizontal() ? i / layout.columns() : i % layout.rows();
                if (col >= layout.columns() || row >= layout.rows()) {
                    continue;
                }
                int cellX = gridX + col * CELL_SIZE;
                int cellY = gridY + row * CELL_SIZE;

                boolean hovered = localMouseX >= cellX && localMouseX < cellX + CELL_SIZE
                        && localMouseY >= cellY && localMouseY < cellY + CELL_SIZE;
                if (hovered) {
                    graphics.fill(cellX, cellY, cellX + CELL_SIZE, cellY + CELL_SIZE, com.killer560.hub.util.HighlightPulse.fill(menu == null ? ThemeAccent.accent(0x80CC6600) : com.killer560.hub.gui.OverlayPalette.alpha(menu.accent(), 0x80)));
                }

                SkyblockItemEntry entry = filtered.get(itemIndex);
                ItemStack stack = SkyblockItemStackFactory.build(entry);
                // Its Item Rarity box from the catalog's tier: the built stack is shared by every item with the same
                // look and carries no lore, so the box cannot come from the stack.
                com.killer560.hub.itemrarity.ItemRarityFeature.drawBox(graphics,
                        com.killer560.hub.itemrarity.ItemRarity.byName(entry.tier()), cellX + 1, cellY + 1, CELL_SIZE - 2);
                com.killer560.hub.gui.ItemCell.draw(graphics, null, stack, cellX + 1, cellY + 1, CELL_SIZE - 2, false);
                if (minionTiers(entry).size() > 1) {
                    // A stack of every tier: a small orange corner mark, like a bundle.
                    graphics.fill(cellX + CELL_SIZE - 5, cellY + 1, cellX + CELL_SIZE - 1, cellY + 5, menu == null ? ThemeAccent.accent(0xFFCC6600) : menu.accent());
                }
                if (hovered) {
                    hoveredEntry = entry;
                }
            }

            if (filtered.isEmpty()) {
                graphics.text(Minecraft.getInstance().font, "§7No matches", gridX, gridY + 4, 0xFFAAAAAA, false);
            }

            // The sort button: left-click cycles the mode forward, right-click back (see the click handler above).
            int footerY = footerLocalY(layout);
            boolean footerHovered = localMouseY >= footerY && localMouseY < footerY + FOOTER_HEIGHT
                    && localMouseX >= 0 && localMouseX < localWidth;
            graphics.fill(1, footerY, localWidth - 1, footerY + FOOTER_HEIGHT - 1, footerHovered ? (menu == null ? ThemeAccent.accent(0x33CC6600) : com.killer560.hub.gui.OverlayPalette.alpha(menu.accent(), 0x33)) : 0x33000000);
            graphics.centeredText(Minecraft.getInstance().font, footerText(cfg, localWidth - 6),
                    localWidth / 2, footerY + (FOOTER_HEIGHT - 8) / 2, menu == null ? 0xFFFFFFFF : menu.text());
            drawBar(graphics, cfg, layout, filtered.size(), localMouseX, localMouseY, localWidth);
        } finally {
            graphics.pose().popMatrix();
        }

        // Tooltip lines are drawn in real screen space (setTooltipForNextFrame ignores the pose transform), so this runs
        // after popMatrix with the untransformed mouseX/mouseY.
        if (hoveredEntry != null && !ItemCraftView.isOpen()) {
            graphics.setTooltipForNextFrame(Minecraft.getInstance().font, buildTooltipLines(hoveredEntry),
                    Optional.empty(), mouseX, mouseY);
        }

        if (ItemCraftView.isOpen()) {
            ItemCraftView.render(graphics, screen.width, screen.height, mouseX, mouseY);
        }
    }

    /** The item's tooltip: its lore from the reference item repo once that has arrived, else what Hypixel's catalog has
     *  (name, tier, category, description, NPC sell price). Ends with the value and a hint line. Public for the craft view. */
    public static List<Component> buildTooltipLines(SkyblockItemEntry entry) {
        // Asked every frame the mouse rests on a cell; the answer only changes with the entry, the reference lore, its price
        // or the tier picker, so the last one built is kept.
        List<SkyblockItemEntry> tiers = minionTiers(entry);
        boolean stack = tiers.size() > 1 && ItemCraftView.openTierList() == null;
        NeuItemData.Info neu = NeuItemData.get(entry.id());
        Long value = SkyblockItemValue.getValue(entry.id());
        if (entry == tipEntry && neu == tipNeu && stack == tipStack && java.util.Objects.equals(value, tipValue)) {
            return tipLines;
        }
        List<Component> built = buildTooltipLines(entry, tiers, stack, neu, value);
        tipEntry = entry;
        tipNeu = neu;
        tipStack = stack;
        tipValue = value;
        tipLines = built;
        return built;
    }

    private static SkyblockItemEntry tipEntry;
    private static NeuItemData.Info tipNeu;
    private static boolean tipStack;
    private static Long tipValue;
    private static List<Component> tipLines = List.of();

    private static List<Component> buildTooltipLines(SkyblockItemEntry entry, List<SkyblockItemEntry> tiers, boolean stack,
                                                     NeuItemData.Info neu, Long value) {
        Font font = Minecraft.getInstance().font;
        List<Component> lines = new ArrayList<>();
        if (stack) {
            lines.add(Component.literal(SkyblockItemStackFactory.tierColorCode(entry.tier()) + minionBaseName(entry)));
            lines.add(Component.literal("\u00a77Tiers " + minionTierLabel(tiers.getFirst()) + "-" + minionTierLabel(tiers.getLast())));
        } else if (neu != null && (neu.displayName() != null || !neu.lore().isEmpty())) {
            lines.add(Component.literal(neu.displayName() != null ? neu.displayName()
                    : SkyblockItemStackFactory.tierColorCode(entry.tier()) + entry.name()));
            neu.lore().forEach(l -> lines.add(Component.literal(l)));
        } else {
            lines.add(Component.literal(SkyblockItemStackFactory.tierColorCode(entry.tier()) + entry.name()));
            if (entry.tier() != null || entry.category() != null) {
                String line = "\u00a77" + (entry.tier() != null ? entry.tier() : "")
                        + (entry.tier() != null && entry.category() != null ? " - " : "")
                        + (entry.category() != null ? SkyblockItemStackFactory.niceCategory(entry.category()) : "");
                lines.add(Component.literal(line));
            }
            if (entry.description() != null) {
                for (String wrapped : wrap(font, entry.description(), 200)) {
                    lines.add(Component.literal("\u00a77" + wrapped));
                }
            }
            if (entry.npcSellPrice() != null) {
                lines.add(Component.literal("\u00a77NPC Sell: \u00a76" + Math.round(entry.npcSellPrice()) + " coins"));
            }
        }
        if (value != null && !stack) {
            lines.add(Component.literal("\u00a77Value: \u00a76" + SkyblockItemValue.formatCoins(value)));
        }
        lines.add(Component.literal(stack ? "\u00a78Left-click to see every tier" : "\u00a78Left-click for crafting/obtain info"));
        return lines;
    }

    static List<String> wrap(Font font, String text, int maxWidth) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return lines;
        }
        String[] words = text.split(" ");
        StringBuilder cur = new StringBuilder();
        for (String w : words) {
            String candidate = cur.isEmpty() ? w : cur + " " + w;
            if (font.width(candidate) > maxWidth && !cur.isEmpty()) {
                lines.add(cur.toString());
                cur = new StringBuilder(w);
            } else {
                cur = new StringBuilder(candidate);
            }
        }
        if (!cur.isEmpty()) {
            lines.add(cur.toString());
        }
        return lines;
    }

    private static boolean inside(int x, int y, int w, int h, double px, double py) {
        return px >= x && px < x + w && py >= y && py < y + h;
    }
}
