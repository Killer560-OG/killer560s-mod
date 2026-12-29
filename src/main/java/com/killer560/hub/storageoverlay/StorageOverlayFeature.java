package com.killer560.hub.storageoverlay;

import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.storageoverlay.mixin.ScreenWidgetInvoker;
import com.killer560.hub.util.mixin.SlotClickInvoker;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.killer560.hub.storageoverlay.StoragePages.OVERVIEW_TITLE;
import static com.killer560.hub.storageoverlay.StoragePages.accountProfilePrefix;
import static com.killer560.hub.storageoverlay.StoragePages.captureIfChanged;
import static com.killer560.hub.storageoverlay.StoragePages.defaultLabelFor;
import static com.killer560.hub.storageoverlay.StoragePages.drawSideButton;
import static com.killer560.hub.storageoverlay.StoragePages.scanOverview;
import static com.killer560.hub.storageoverlay.StoragePages.shouldHideVanilla;
import static com.killer560.hub.storageoverlay.StoragePages.storageKeyForTitle;

import static com.killer560.hub.storageoverlay.StoragePages.OVERVIEW_TITLE;
import static com.killer560.hub.storageoverlay.StoragePages.accountProfilePrefix;
import static com.killer560.hub.storageoverlay.StoragePages.captureIfChanged;
import static com.killer560.hub.storageoverlay.StoragePages.defaultLabelFor;
import static com.killer560.hub.storageoverlay.StoragePages.drawSideButton;
import static com.killer560.hub.storageoverlay.StoragePages.scanOverview;
import static com.killer560.hub.storageoverlay.StoragePages.shouldHideVanilla;
import static com.killer560.hub.storageoverlay.StoragePages.storageKeyForTitle;

/** Storage Overlay: whenever an Ender Chest page or Backpack is opened its contents are captured and persisted, and a
 *  grid of every known storage for the current account and profile is drawn beside the real menu. */
public final class StorageOverlayFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-storageoverlay");
    private static final String ELEMENT_ID = "storage_overlay";
    private static final int SLOT_SIZE = 18;
    private static final int PANEL_WIDTH = SLOT_SIZE * 9 + 4;
    private static final int PADDING = 6;

    /** The one storage the grid is narrowed to, or null for all. */
    private static String focusKey = null;

    /** The cached slot Storage Item Search asked to point at, and how long for. */
    private static String highlightKey = null;
    private static int highlightIndex = -1;
    private static long highlightUntil = 0L;
    /** Set alongside the highlight so the next render scrolls the grid to it exactly once. */
    private static String pendingScrollKey = null;

    private StorageOverlayFeature() {
    }

    /** Points the grid at one cached slot and scrolls to it; the grid draws the outline itself because the real slots are hidden. */
    public static void highlightItem(String key, int contentIndex, long durationMs) {
        if (key == null || contentIndex < 0) return;
        highlightKey = key;
        highlightIndex = contentIndex;
        highlightUntil = System.currentTimeMillis() + durationMs;
        pendingScrollKey = key;
    }

    /** Narrows the grid to one storage (null clears it). */
    public static void setFocus(String key) { focusKey = key; }

    public static void register() {
        // Every real slot is hidden under the overlay: blank overlay space must not hover or click the slot under it.
        com.killer560.hub.containercover.ContainerCover.registerFull(s -> StorageOverlayConfig.getInstance().isEnabled()
                && s instanceof AbstractContainerScreen<?> && shouldHideVanilla(s.getTitle()));
        HudElementRegistry.register(new HudElement() {
            @Override
            public String id() { return ELEMENT_ID; }

            @Override
            public String displayName() { return "Storage Overlay"; }

            // One unit: width()/height() report local size * slider scale, and everything else (the clamp, the HUD editor's
            // box, the render pose) multiplies that by the HudConfig scale.
            @Override
            public int defaultX() {
                int screenWidth = Minecraft.getInstance().getWindow().getGuiScaledWidth();
                return Math.max(0, (screenWidth - Math.round(width() * hudEditorScale())) / 2);
            }

            @Override
            public int defaultY() { return 20; }

            // X is always the center (a saved x could not stay centered as the width changes, and the editor saves one on any
            // click); a saved y is honored, in the registry's Auto Scale baseline units.
            @Override
            public int[] layoutPosition() {
                Minecraft client = Minecraft.getInstance();
                var window = client == null ? null : client.getWindow();
                if (window == null) return null;
                int screenWidth = window.getGuiScaledWidth();
                int screenHeight = window.getGuiScaledHeight();
                float drawScale = hudEditorScale();
                int x = Math.max(0, (screenWidth - Math.round(width() * drawScale)) / 2);
                int y = defaultY();
                com.killer560.hub.hud.HudConfig hud = com.killer560.hub.hud.HudConfig.getInstance();
                if (hud.hasPosition(ELEMENT_ID)) {
                    int[] saved = hud.getPosition(ELEMENT_ID, x, y);
                    y = Math.round(saved[1] * com.killer560.hub.hud.AutoScale.current());
                }
                int drawnHeight = Math.round(height() * drawScale);
                y = Math.max(0, Math.min(y, screenHeight - Math.min(drawnHeight, screenHeight)));
                return new int[]{x, y};
            }

            @Override
            public int width() {
                // The registry's contract is on-screen size == width() * HudConfig scale, so the slider scale lives here.
                return Math.max(1, Math.round(gridWidthLocal() * StorageOverlayConfig.getInstance().getScale()));
            }

            @Override
            public int height() {
                // 160 is not the real drawn height (the viewport runs down to the Inventory panel); the real height would
                // more than double the HUD editor's click box, which already swallows clicks meant for HUDs under it.
                return Math.max(1, Math.round(160 * StorageOverlayConfig.getInstance().getScale()));
            }

            @Override
            public boolean isEnabledInSettings() {
                return StorageOverlayConfig.getInstance().isEnabled();
            }

            @Override
            public void render(GuiGraphicsExtractor graphics, int x, int y) {
                // HUD editor preview: the real grid only draws while a storage screen is open, so show its footprint.
                int w = width();
                int h = height();
                graphics.fill(x, y, x + w, y + h, 0x40000000);
                graphics.outline(x, y, w, h, 0x80FFFFFF);
                graphics.text(Minecraft.getInstance().font, "§bStorage Overlay (shown when a storage is open)", x + 3, y + 3, 0xFFFFFFFF);
            }
        });

        // The previous screen is discarded, so a rename box added to it has nothing left to commit into.
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            renamingKey = null;
            renamingBox = null;
            renamingScreen = null;
        });
    }

    /** Called from {@link com.killer560.hub.storageoverlay.mixin.StorageOverlayContainerMixin} on every container
     *  screen's render pass; draws the grid of known storages when the open screen is a tracked storage. */
    public static void onContainerScreenRender(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics,
                                                int mouseX, int mouseY) {
        try {
            if (!StorageOverlayConfig.getInstance().isEnabled()) return;
            // Every container screen runs this every frame; the memoized check keeps non-storage screens cheap.
            if (!shouldHideVanilla(screen.getTitle())) return;
            String title = screen.getTitle().getString();
            String activeKey = storageKeyForTitle(title);
            // The grid also shows on the overview, where activeKey stays null.
            boolean isOverview = title.equals(OVERVIEW_TITLE);
            if (activeKey == null && !isOverview) return;
            // The real inventory cannot move (Slot.x/y are final): it is hidden and a replacement panel is drawn at the
            // bottom, with clicks and hover redirected to the real slots by index (handleInventoryClick, SlotClickInvoker).
            renderInventoryPanel(screen, graphics, mouseX, mouseY);
            lastDrawnScreen = screen;
            // Re-scanned every frame: the first scan can run before the icons sync (markKnown/unmarkKnown are no-ops once settled).
            if (isOverview && screen.getMenu() instanceof ChestMenu overviewMenu) {
                scanOverview(overviewMenu);
            }
            if (activeKey != null && screen.getMenu() instanceof ChestMenu activeMenu) {
                captureIfChanged(activeMenu, activeKey);
            }
            HudElement element = HudElementRegistry.byId(ELEMENT_ID);
            if (element == null) return;
            // The real grid, over a real storage menu; the element's render() only draws a label for the HUD
            // editor. Open a storage, then the editor within HudSeen.GRACE_MS, and it becomes draggable.
            HudSeen.markDrawn(ELEMENT_ID);
            lastPos = HudElementRegistry.resolvePosition(element);
            // The slider scale times the HUD editor's own scale, the number the registry clamps with (see totalScale()).
            lastScale = totalScale();

            String prefix = accountProfilePrefix();
            StorageOverlayCache storageCache = StorageOverlayCache.getInstance();
            int columns = effectiveColumns();
            int lineHeight = Minecraft.getInstance().font.lineHeight;
            // The laid-out panels are kept until the cache, account/profile, focus, column count or font changes.
            LayoutMemo memo = layoutMemo;
            List<PanelLayout> layout;
            int contentHeight;
            if (memo != null && memo.cache() == storageCache && memo.version() == storageCache.version()
                    && memo.prefix().equals(prefix) && java.util.Objects.equals(memo.focus(), focusKey)
                    && memo.columns() == columns && memo.lineHeight() == lineHeight) {
                layout = memo.layout();
                contentHeight = memo.contentHeight();
            } else {
                List<String> keys = storageCache.knownKeysFor(prefix);
                boolean complete = true;
                // Ender Chest pages before Backpacks, numerically within each (see storageOrderKey). A null value means
                // known to exist but not opened yet.
                Map<String, List<ItemStack>> ordered = new TreeMap<>((x, y) -> {
                    int[] ox = storageOrderKey(x, prefix);
                    int[] oy = storageOrderKey(y, prefix);
                    return ox[0] != oy[0] ? Integer.compare(ox[0], oy[0]) : Integer.compare(ox[1], oy[1]);
                });
                for (String key : keys) {
                    List<ItemStack> contents = storageCache.peek(key);
                    if (contents == null && storageCache.hasContents(key)) {
                        complete = false; // not decodable this frame: do not memoize the layout
                    }
                    ordered.put(key, contents);
                }
                // Focus mode leaves one entry, so layout, scroll and hit-testing need no special case.
                if (focusKey != null) {
                    if (ordered.containsKey(focusKey)) {
                        List<ItemStack> only = ordered.get(focusKey);
                        ordered = new LinkedHashMap<>();
                        ordered.put(focusKey, only);
                    } else {
                        // No longer cached for this account/profile: drop the focus rather than strand an empty grid.
                        focusKey = null;
                    }
                }
                layout = layoutPanels(ordered);
                contentHeight = 0;
                for (PanelLayout p : layout) {
                    contentHeight = Math.max(contentHeight, p.y() + p.height());
                }
                layoutMemo = complete ? new LayoutMemo(storageCache, storageCache.version(), prefix, focusKey, columns,
                        lineHeight, layout, contentHeight) : null;
            }
            if (layout.isEmpty()) {
                lastPanelBounds.clear();
                lastLabelBounds.clear();
                // Zero the viewport so the hit-tests cannot claim a stale rectangle; the side buttons still work.
                lastViewportWidthPx = 0;
                lastViewportHeightPx = 0;
                drawSideButtons(graphics, mouseX, mouseY);
                return;
            }
            int viewportWidthLocal = gridWidthLocal();
            // The viewport ends above the relocated Inventory panel; scrolling reaches the rest.
            int viewportBottomPx = inventoryPanelTopY() - 6;
            int viewportHeightPx = Math.max(SLOT_SIZE + PADDING, viewportBottomPx - lastPos[1]);
            int viewportHeightLocal = Math.max(1, (int) (viewportHeightPx / lastScale));
            lastMaxScroll = Math.max(0, contentHeight - viewportHeightLocal);
            applyPendingScroll(layout, viewportHeightLocal);
            scrollOffset = Math.max(0, Math.min(scrollOffset, lastMaxScroll));
            lastViewportWidthPx = (int) (viewportWidthLocal * lastScale);
            lastViewportHeightPx = viewportHeightPx;

            // The cursor is converted to grid-local coordinates only while over the clipped viewport.
            boolean mouseOverViewport = mouseX >= lastPos[0] && mouseX <= lastPos[0] + lastViewportWidthPx
                    && mouseY >= lastPos[1] && mouseY <= lastPos[1] + lastViewportHeightPx;
            double localMouseX = mouseOverViewport ? (mouseX - lastPos[0]) / lastScale : Double.NaN;
            double localMouseY = mouseOverViewport ? (mouseY - lastPos[1]) / lastScale + scrollOffset : Double.NaN;

            // A solid background behind the whole viewport, in screen coordinates (unaffected by the scroll translate). While
            // renaming, a hole is left for the box (up to 4 strips) so nothing of ours is drawn under its text.
            int viewportBg = StorageOverlayConfig.getInstance().colours().viewportBg();
            int vx0 = lastPos[0] - 4;
            int vy0 = lastPos[1] - 4;
            int vx1 = lastPos[0] + lastViewportWidthPx + 4;
            int vy1 = lastPos[1] + lastViewportHeightPx + 4;
            if (renamingBox == null) {
                graphics.fill(vx0, vy0, vx1, vy1, viewportBg);
            } else {
                int bx0 = renamingBox.getX();
                int by0 = renamingBox.getY();
                int bx1 = bx0 + renamingBox.getWidth();
                int by1 = by0 + renamingBox.getHeight();
                if (by0 > vy0) {
                    graphics.fill(vx0, vy0, vx1, by0, viewportBg);
                }
                if (by1 < vy1) {
                    graphics.fill(vx0, by1, vx1, vy1, viewportBg);
                }
                int midTop = Math.max(vy0, by0);
                int midBottom = Math.min(vy1, by1);
                if (bx0 > vx0) {
                    graphics.fill(vx0, midTop, bx0, midBottom, viewportBg);
                }
                if (bx1 < vx1) {
                    graphics.fill(bx1, midTop, vx1, midBottom, viewportBg);
                }
            }

            graphics.enableScissor(lastPos[0], lastPos[1],
                    lastPos[0] + lastViewportWidthPx, lastPos[1] + lastViewportHeightPx);
            try {
                graphics.pose().pushMatrix();
                try {
                    graphics.pose().translate(lastPos[0], lastPos[1]);
                    graphics.pose().scale(lastScale, lastScale);
                    graphics.pose().translate(0, -scrollOffset);
                    renderGrid(graphics, layout, prefix, activeKey, viewportHeightLocal,
                            localMouseX, localMouseY, mouseX, mouseY);
                } finally {
                    graphics.pose().popMatrix();
                }
            } finally {
                graphics.disableScissor();
            }

            if (lastMaxScroll > 0) {
                drawScrollBar(graphics, viewportWidthLocal, viewportHeightLocal, contentHeight);
            }
            drawSideButtons(graphics, mouseX, mouseY);
            // Vanilla drew the carried item earlier in this pass and the grid covers it: redraw it on top.
            screen.extractCarriedItem(graphics, mouseX, mouseY);
        } catch (Exception e) {
            LOGGER.error("Failed to render Storage Overlay", e);
        }
    }

    /** Whether an item is picked up in this menu; the mixin blocks unclaimed clicks then, so vanilla cannot throw it. */
    public static boolean isHoldingCarriedItem(AbstractContainerScreen<?> screen) {
        return !screen.getMenu().getCarried().isEmpty();
    }

    /** A thin scroll indicator right of the grid, in screen coordinates (outside the grid's own transform). */
    private static void drawScrollBar(GuiGraphicsExtractor graphics, int viewportWidthLocal, int viewportHeightLocal, int contentHeight) {
        int barX = lastPos[0] + (int) (viewportWidthLocal * lastScale) + 3;
        int barY = lastPos[1];
        int barH = lastViewportHeightPx;
        int barW = 4;
        graphics.fill(barX, barY, barX + barW, barY + barH, 0x66000000);
        float knobFrac = Math.min(1f, viewportHeightLocal / (float) contentHeight);
        int knobH = Math.max(10, (int) (barH * knobFrac));
        float pct = lastMaxScroll > 0 ? scrollOffset / lastMaxScroll : 0f;
        int knobY = barY + (int) (pct * (barH - knobH));
        graphics.fill(barX, knobY, barX + barW, knobY + knobH, 0xCCFFFFFF);
    }

    /** Scrolls once, on the first frame after {@link #highlightItem}, so the asked-for slot is roughly centered. */
    private static void applyPendingScroll(List<PanelLayout> layout, int viewportHeightLocal) {
        if (pendingScrollKey == null) return;
        var font = Minecraft.getInstance().font;
        for (PanelLayout p : layout) {
            if (!p.key().equals(pendingScrollKey)) continue;
            int labelHeight = font.lineHeight + 4;
            int rowIndex = p.contents() == null || highlightIndex < 0 ? 0 : highlightIndex / 9;
            int rowY = p.y() + labelHeight + rowIndex * SLOT_SIZE;
            scrollOffset = Math.max(0f, Math.min(lastMaxScroll, rowY - viewportHeightLocal / 2f + SLOT_SIZE / 2f));
            break;
        }
        // Cleared either way, or a key missing from the grid would fight the player's scrolling every frame.
        pendingScrollKey = null;
    }

    /** The Back / Search / Scan All buttons down the left of the grid, in screen coordinates. */
    private static void drawSideButtons(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        lastBackButton = null;
        lastSearchButton = null;
        lastScanButton = null;
        lastDumpSlot = null;
        lastTakeSlot = null;
        if (lastPos == null) return;
        String scanLabel = scanButtonLabel();
        // Wide enough for "Stop 12/27"; all buttons share the width.
        int w = Math.max(Math.max(58, Minecraft.getInstance().font.width(scanLabel) + 10),
                StoragePages.sideButtonWidth.getAsInt());
        int h = 16;
        // With no room on the left, the buttons go in a row above the grid (the viewport background starts at y - 4).
        int leftX = lastPos[0] - w - 6;
        boolean besideGrid = leftX >= 2;
        int x = besideGrid ? leftX : lastPos[0];
        int y = besideGrid ? lastPos[1] : Math.max(0, lastPos[1] - h - 6);
        if (focusKey != null) {
            drawSideButton(graphics, x, y, w, h, "< Back", mouseX, mouseY);
            lastBackButton = new int[]{x, y, w, h};
            if (besideGrid) {
                y += h + 4;
            } else {
                x += w + 4;
            }
        }
        if (StoragePages.searchOpener != null) {
            drawSideButton(graphics, x, y, w, h, "Search", mouseX, mouseY);
            lastSearchButton = new int[]{x, y, w, h};
            if (besideGrid) {
                y += h + 4;
            } else {
                x += w + 4;
            }
        }
        // Scan All opens every real page and backpack in turn (StorageScanAll); while it runs this button shows progress and stops it.
        drawSideButton(graphics, x, y, w, h, scanLabel, mouseX, mouseY);
        lastScanButton = new int[]{x, y, w, h};
        lastDumpSlot = besideGrid ? new int[]{x, y + h + 4, w, h} : new int[]{x + w + 4, y, w, h};
        lastTakeSlot = besideGrid ? new int[]{x, y + 2 * (h + 4), w, h} : new int[]{x + 2 * (w + 4), y, w, h};
        lastDumpScreen = com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance());
    }

    /** Where Take All From Chest sits (below Dump Into Chest, or next in the row), or null. */
    public static int[] takeSlot(Object screen) {
        return lastTakeSlot != null && lastDumpScreen == screen ? lastTakeSlot : null;
    }

    /** Where Dump Into Chest sits on this screen (below Scan All, or next in the row), or null without the side buttons. */
    public static int[] dumpSlot(Object screen) {
        return lastDumpSlot != null && lastDumpScreen == screen ? lastDumpSlot : null;
    }

    /** "Scan All", or while a scan runs "Stop" and its progress ("..." until the Storage menu is read). */
    public static String scanButtonLabel() {
        StoragePages.Scan scan = StoragePages.scan;
        if (scan == null || !Activities.isRunning("storagescan")) return "Scan All";
        int total = scan.pagesTotal();
        return total < 0 ? "Stop ..." : "Stop " + scan.pagesDone() + "/" + total;
    }

    /** The Scan All button's press: starts a storage-only scan, or stops the running one. */
    public static void pressScanAll() {
        if (Activities.isRunning("storagescan")) {
            Activities.stop("storagescan", "stopped from the Storage Overlay");
            return;
        }
        if (StoragePages.scan == null) return;
        if (StoragePages.scan == null) return;
        Minecraft client = Minecraft.getInstance();
        if (client.player != null
                && com.killer560.hub.compat.McCompat.screen(client) instanceof AbstractContainerScreen<?>) {
            client.player.closeContainer(); // tells the server too; the scan opens each page by its command
        }
        StoragePages.scan.start();
    }

    private static boolean handleSideButtonClick(double mouseX, double mouseY) {
        if (lastBackButton != null && inside(lastBackButton, mouseX, mouseY)) {
            focusKey = null;
            scrollOffset = 0f;
            return true;
        }
        if (lastSearchButton != null && StoragePages.searchOpener != null && inside(lastSearchButton, mouseX, mouseY)) {
            StoragePages.searchOpener.run();
            return true;
        }
        if (lastScanButton != null && inside(lastScanButton, mouseX, mouseY)) {
            pressScanAll();
            return true;
        }
        return false;
    }

    private static boolean inside(int[] rect, double x, double y) {
        return x >= rect[0] && x < rect[0] + rect[2] && y >= rect[1] && y < rect[1] + rect[3];
    }

    /** The mixin's mouse-scroll hook: scrolls only while the cursor is over the grid's viewport. */
    public static boolean handleScroll(double mouseX, double mouseY, double scrollDeltaY) {
        if (lastPos == null || lastViewportHeightPx <= 0) return false;
        // The rename box keeps its screen position (see startRename), so scrolling is blocked during a rename.
        if (renamingKey != null) return false;
        if (mouseX < lastPos[0] || mouseX > lastPos[0] + lastViewportWidthPx
                || mouseY < lastPos[1] || mouseY > lastPos[1] + lastViewportHeightPx) {
            return false;
        }
        scrollOffset = (float) Math.max(0, Math.min(lastMaxScroll, scrollOffset - scrollDeltaY * SLOT_SIZE * 1.5));
        return true;
    }

    /** {@code [type, number]} for ordering the grid: type 0 Ender Chest, 1 Backpack, then the number as an
     *  int (not a string compare). Equal keys would be treated as duplicates by the TreeMap, so each page needs its own. */
    private static int[] storageOrderKey(String key, String prefix) {
        String local = key.substring(prefix.length() + 1);
        if (local.startsWith("enderchest_")) return new int[]{0, parseIntSafe(local.substring("enderchest_".length()))};
        if (local.startsWith("backpack_")) return new int[]{1, parseIntSafe(local.substring("backpack_".length()))};
        return new int[]{2, 0};
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    /** The relocated Inventory panel's screen origin and scale from the last render; {@code lastInventoryBounds} is its
     *  item grid in local (pre-scale) coordinates, and {@code lastInventorySlotBase} the real slot index of its slot 0. */
    private static int[] lastInventoryOrigin = null;
    private static float lastInventoryScale = 1.0f;
    private static int[] lastInventoryBounds = null;
    private static int lastInventorySlotBase = 0;
    /** The Inventory panel's drawn {width, height} after scale, from the most recent render. */
    private static int[] lastInventorySize = null;
    /** The screen the overlay last drew on, so {@link #drawnRects} never answers with another screen's layout. */
    private static net.minecraft.client.gui.screens.Screen lastDrawnScreen = null;

    /** Everything the overlay drew on {@code screen} last frame, as {x0, y0, x1, y1} in GUI units (viewport, Inventory
     *  panel, side buttons); empty when it is not drawing there. */
    public static List<int[]> drawnRects(net.minecraft.client.gui.screens.Screen screen) {
        List<int[]> out = new ArrayList<>();
        if (screen == null || screen != lastDrawnScreen) return out;
        if (lastPos != null && lastViewportWidthPx > 0 && lastViewportHeightPx > 0) {
            // background margin 4 on every side, the scroll bar 3..7 right of the grid
            out.add(new int[]{lastPos[0] - 4, lastPos[1] - 4, lastPos[0] + lastViewportWidthPx + 8,
                    lastPos[1] + lastViewportHeightPx + 4});
        }
        if (lastInventoryOrigin != null && lastInventorySize != null) {
            out.add(new int[]{lastInventoryOrigin[0], lastInventoryOrigin[1],
                    lastInventoryOrigin[0] + lastInventorySize[0], lastInventoryOrigin[1] + lastInventorySize[1]});
        }
        for (int[] b : new int[][]{lastBackButton, lastSearchButton, lastScanButton}) {
            if (b != null) {
                out.add(new int[]{b[0], b[1], b[0] + b[2], b[1] + b[3]});
            }
        }
        return out;
    }

    /** The Inventory panel's local (pre-scale) height: 4 rows. */
    private static int inventoryPanelHeight() { return 4 * SLOT_SIZE + Minecraft.getInstance().font.lineHeight + 6; }

    /** The Inventory panel's on-screen top Y after scale; the grid's viewport cap uses it, so it follows the current scale. */
    private static int inventoryPanelTopY() {
        float scale = StorageOverlayConfig.getInstance().getScale();
        int scaledHeight = (int) (inventoryPanelHeight() * scale);
        return inventoryOriginY(scaledHeight);
    }

    /** The Inventory panel's top for a drawn height: the screen bottom, or just above the Inventory Search bar's fixed spot. */
    private static int inventoryOriginY(int scaledHeight) {
        int y = Minecraft.getInstance().getWindow().getGuiScaledHeight() - scaledHeight - 8;
        int[] bar = StoragePages.searchBarRect.apply(com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance()));
        return bar == null ? y : Math.max(0, Math.min(y, bar[1] - scaledHeight));
    }

    /** Draws the player inventory as its own panel in the grid's style; the real slots are hidden and clicks go to them
     *  by index ({@link #handleInventoryClick}). Scaling keeps its bottom-centered anchor. */
    private static void renderInventoryPanel(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics,
                                              int mouseX, int mouseY) {
        List<Slot> slots = screen.getMenu().slots;
        int base = Math.max(0, slots.size() - 36);
        int count = slots.size() - base;
        if (count <= 0) {
            lastInventoryBounds = null;
            lastInventoryOrigin = null;
            return;
        }

        StorageOverlayConfig cfg = StorageOverlayConfig.getInstance();
        var font = Minecraft.getInstance().font;
        com.killer560.hub.gui.PanelColours theme = cfg.colours();
        int textColor = theme.text();
        int bg = theme.panelBg();
        int border = theme.border();

        int rows = Math.max(1, (int) Math.ceil(count / 9.0));
        int panelHeight = rows * SLOT_SIZE + font.lineHeight + 6;
        float scale = cfg.getScale();
        int scaledWidth = (int) (PANEL_WIDTH * scale);
        int scaledHeight = (int) (panelHeight * scale);
        int originX = (Minecraft.getInstance().getWindow().getGuiScaledWidth() - scaledWidth) / 2;
        int originY = inventoryOriginY(scaledHeight);
        lastInventoryOrigin = new int[]{originX, originY};
        lastInventoryScale = scale;
        lastInventorySize = new int[]{scaledWidth, scaledHeight};

        double localMouseX = (mouseX - originX) / scale;
        double localMouseY = (mouseY - originY) / scale;

        graphics.pose().pushMatrix();
        try {
            graphics.pose().translate(originX, originY);
            graphics.pose().scale(scale, scale);

            graphics.fill(0, 0, PANEL_WIDTH, panelHeight, bg);
            graphics.outline(0, 0, PANEL_WIDTH, panelHeight, border);
            graphics.text(font, "Inventory", 3, 3, textColor, theme.textShadow());

            int gridY = font.lineHeight + 4;
            drawSlotCells(graphics, 2, gridY, rows, theme);

            lastInventoryBounds = new int[]{2, gridY, 9 * SLOT_SIZE, rows * SLOT_SIZE};
            lastInventorySlotBase = base;

            ItemStack hoveredStack = null;
            for (int i = 0; i < count; i++) {
                ItemStack stack = slots.get(base + i).getItem();
                if (stack == null || stack.isEmpty()) continue;
                int slotX = (i % 9) * SLOT_SIZE + 2 + 1;
                int slotY = gridY + (i / 9) * SLOT_SIZE + 1;
                com.killer560.hub.gui.ItemCell.draw(graphics, font, stack, slotX, slotY, 16); // with its rarity box
                if (localMouseX >= slotX && localMouseX < slotX + 16
                        && localMouseY >= slotY && localMouseY < slotY + 16) {
                    hoveredStack = stack;
                }
            }
            if (hoveredStack != null) {
                StoragePages.itemTooltip.draw(graphics, font, hoveredStack, mouseX, mouseY);
            }
        } finally {
            graphics.pose().popMatrix();
        }
    }

    /** Redirects a click on the Inventory panel to the real slot via {@link SlotClickInvoker}: shift sends a quick-move,
     *  otherwise a normal pickup/place. Dragging across relocated slots is not supported. */
    public static boolean handleInventoryClick(AbstractContainerScreen<?> screen, double mouseX, double mouseY,
                                                int button, boolean shiftDown) {
        if (lastInventoryBounds == null || lastInventoryOrigin == null) return false;
        double localX = (mouseX - lastInventoryOrigin[0]) / lastInventoryScale;
        double localY = (mouseY - lastInventoryOrigin[1]) / lastInventoryScale;
        int x = lastInventoryBounds[0];
        int y = lastInventoryBounds[1];
        int w = lastInventoryBounds[2];
        int h = lastInventoryBounds[3];
        if (localX < x || localX >= x + w || localY < y || localY >= y + h) return false;
        int col = (int) ((localX - x) / SLOT_SIZE);
        int row = (int) ((localY - y) / SLOT_SIZE);
        List<Slot> slots = screen.getMenu().slots;
        int realIndex = lastInventorySlotBase + row * 9 + col;
        if (realIndex < lastInventorySlotBase || realIndex >= slots.size()) return false;
        Slot slot = slots.get(realIndex);
        ContainerInput clickType = shiftDown ? ContainerInput.QUICK_MOVE : ContainerInput.PICKUP;
        ((SlotClickInvoker) (Object) screen).killer560smod$slotClicked(slot, slot.index, button, clickType);
        return true;
    }

    /** The last render's screen position and scale, each panel's local bounds, and the grid's on-screen clip box; used to
     *  hit-test clicks and scrolls. */
    private static int[] lastPos = null;
    private static float lastScale = 1.0f;
    private static float scrollOffset = 0f;
    private static float lastMaxScroll = 0f;
    private static int lastViewportWidthPx = 0;
    private static int lastViewportHeightPx = 0;
    private static final Map<String, int[]> lastPanelBounds = new LinkedHashMap<>();
    /** Screen rects {x, y, w, h} of the side buttons from the last render, or null when not drawn. */
    private static int[] lastBackButton = null;
    private static int[] lastSearchButton = null;
    private static int[] lastScanButton = null;
    private static int[] lastDumpSlot = null;
    private static int[] lastTakeSlot = null;
    private static Object lastDumpScreen = null;
    /** The label strip of each panel from the last render: what a double-click is tested against to start a rename. */
    private static final Map<String, int[]> lastLabelBounds = new LinkedHashMap<>();
    private static final int PLACEHOLDER_HEIGHT = 18;

    /** The storage key being renamed, its {@link EditBox} and the screen holding it (cleared together by {@link #onScreenOpen}). */
    private static String renamingKey = null;
    private static EditBox renamingBox = null;
    private static AbstractContainerScreen<?> renamingScreen = null;

    /** Starts an inline rename of {@code key} with a text box over the label; commits any rename in progress first. */
    private static void startRename(AbstractContainerScreen<?> screen, String key) {
        commitRename();
        int[] label = lastLabelBounds.get(key);
        if (label == null || lastPos == null) return;
        // Mirrors renderGrid's translate/scale/scroll transform so the box lands over its label; the box's font is not scaled.
        int screenX = lastPos[0] + (int) (label[0] * lastScale);
        int screenY = lastPos[1] + (int) ((label[1] - scrollOffset) * lastScale);
        int screenW = Math.max(40, (int) (label[2] * lastScale));
        int screenH = Math.max(12, (int) (label[3] * lastScale));
        com.killer560.hub.gui.CommitEditBox box = new com.killer560.hub.gui.CommitEditBox(Minecraft.getInstance().font,
                screenX, screenY, screenW, screenH, Component.empty());
        box.appliesOnFinish(() -> {
            if (renamingBox == box) commitRename(); // a stale apply of an earlier box must not end the next rename
        });
        box.setMaxLength(48);
        box.setBordered(true);
        String prefix = accountProfilePrefix();
        box.setValue(displayLabel(key, prefix));
        ((ScreenWidgetInvoker) (Object) screen).killer560smod$addRenderableWidget(box);
        screen.setFocused(box);
        box.setFocused(true);
        renamingKey = key;
        renamingBox = box;
        renamingScreen = screen;
    }

    /** Saves the rename in progress (if any) and removes its EditBox; called on Enter or a click outside the box. */
    public static void commitRename() {
        if (renamingKey == null) return;
        String value = renamingBox != null ? renamingBox.getValue().trim() : "";
        String prefix = accountProfilePrefix();
        String defaultLabel = defaultLabelFor(renamingKey, prefix);
        StorageOverlayConfig.getInstance().setCustomName(renamingKey, value.equals(defaultLabel) ? null : value);
        StorageOverlayConfig.getInstance().save();
        if (renamingScreen != null && renamingBox != null) {
            renamingScreen.setFocused(null);
            ((ScreenWidgetInvoker) (Object) renamingScreen).killer560smod$removeWidget(renamingBox);
        }
        renamingKey = null;
        renamingBox = null;
        renamingScreen = null;
    }

    public static boolean isRenamePending() { return renamingKey != null; }

    /** Forwards a key press to the rename box. {@link EditBox#keyPressed} leaves plain letters unclaimed (they arrive via
     *  charTyped), so the mixin always consumes the key, or a letter would reach the movement keybinds. */
    public static void forwardKeyToRenameBox(KeyEvent event) {
        if (renamingBox != null) {
            renamingBox.keyPressed(event);
        }
    }

    /** Whether the screen position is inside the active rename box (the mixin leaves such a click to vanilla). */
    public static boolean isRenameClickInsideBox(double mouseX, double mouseY) {
        if (renamingBox == null) return false;
        return mouseX >= renamingBox.getX() && mouseX < renamingBox.getX() + renamingBox.getWidth()
                && mouseY >= renamingBox.getY() && mouseY < renamingBox.getY() + renamingBox.getHeight();
    }

    /** On a double-click, starts renaming the panel whose label strip was hit (any panel, active or not). */
    public static boolean handleDoubleClick(AbstractContainerScreen<?> screen, double mouseX, double mouseY) {
        if (lastPos == null || lastLabelBounds.isEmpty()) return false;
        if (mouseX < lastPos[0] || mouseX > lastPos[0] + lastViewportWidthPx
                || mouseY < lastPos[1] || mouseY > lastPos[1] + lastViewportHeightPx) {
            return false;
        }
        double localX = (mouseX - lastPos[0]) / lastScale;
        double localY = (mouseY - lastPos[1]) / lastScale + scrollOffset;
        for (Map.Entry<String, int[]> entry : lastLabelBounds.entrySet()) {
            int[] bounds = entry.getValue();
            if (localX < bounds[0] || localX > bounds[0] + bounds[2] || localY < bounds[1] || localY > bounds[1] + bounds[3]) {
                continue;
            }
            startRename(screen, entry.getKey());
            return true;
        }
        return false;
    }

    /** One panel's position and size in the grid's local coordinates, from {@link #layoutPanels}. */
    private record PanelLayout(String key, List<ItemStack> contents, int x, int y, int height) {
    }

    /** The last grid layout and what it was built from. */
    private record LayoutMemo(StorageOverlayCache cache, int version, String prefix, String focus, int columns,
                              int lineHeight, List<PanelLayout> layout, int contentHeight) {
    }

    private static LayoutMemo layoutMemo;

    /** The HUD editor's scale for this element times the global HUD scale (and Auto Scale), as
     *  {@code HudElementRegistry.resolveScale} computes it; the registry multiplies width()/height() by it, so rendering must too. */
    private static float hudEditorScale() {
        com.killer560.hub.hud.HudConfig hud = com.killer560.hub.hud.HudConfig.getInstance();
        return hud.getScale(ELEMENT_ID, 1.0f) * hud.getEffectiveGlobalScale();
    }

    /** The scale the grid is drawn at: the overlay scale slider times the HUD editor's per-element scale. The Inventory
     *  panel is not part of this element and stays on the slider alone. */
    private static float totalScale() {
        float scale = StorageOverlayConfig.getInstance().getScale() * hudEditorScale();
        return scale > 0f ? scale : StorageOverlayConfig.getInstance().getScale();
    }

    private static int columnsWidthLocal(int columns) { return PANEL_WIDTH * columns + PADDING * (columns - 1); }

    /** The configured column count, reduced until the grid fits the screen: a clamp cannot rescue a grid wider than the
     *  screen (columns past the edge are unreachable), while dropping a column keeps it usable and centered. */
    private static int effectiveColumns() {
        int columns = StorageOverlayConfig.getInstance().getColumns();
        Minecraft client = Minecraft.getInstance();
        var window = client == null ? null : client.getWindow();
        if (window == null) return columns;
        float scale = totalScale();
        int screenWidth = window.getGuiScaledWidth();
        while (columns > StorageOverlayConfig.MIN_COLUMNS
                && Math.round(columnsWidthLocal(columns) * scale) > screenWidth) {
            columns--;
        }
        return columns;
    }

    /** The grid's local (pre-scale) width for {@link #effectiveColumns()}, shared by width(), the viewport and layout. */
    private static int gridWidthLocal() { return columnsWidthLocal(effectiveColumns()); }

    /** Lays out every known storage into the grid, top to bottom; layout math only, no drawing. */
    private static List<PanelLayout> layoutPanels(Map<String, List<ItemStack>> storages) {
        var font = Minecraft.getInstance().font;
        List<PanelLayout> result = new ArrayList<>();
        int columns = effectiveColumns();
        int col = 0;
        int rowX = 0;
        int rowY = 0;
        int rowTallest = 0;
        for (Map.Entry<String, List<ItemStack>> entry : storages.entrySet()) {
            List<ItemStack> contents = entry.getValue();
            int panelHeight = contents == null
                    ? PLACEHOLDER_HEIGHT
                    : Math.max(1, (int) Math.ceil(contents.size() / 9.0)) * SLOT_SIZE + font.lineHeight + 6;
            result.add(new PanelLayout(entry.getKey(), contents, rowX, rowY, panelHeight));
            rowTallest = Math.max(rowTallest, panelHeight);
            col++;
            if (col >= columns) {
                col = 0;
                rowX = 0;
                rowY += rowTallest + PADDING;
                rowTallest = 0;
            } else {
                rowX += PANEL_WIDTH + PADDING;
            }
        }
        return result;
    }

    private static void renderGrid(GuiGraphicsExtractor graphics, List<PanelLayout> layout,
                                    String prefix, String activeKey, int viewportHeightLocal,
                                    double localMouseX, double localMouseY, int realMouseX, int realMouseY) {
        StorageOverlayConfig cfg = StorageOverlayConfig.getInstance();
        var font = Minecraft.getInstance().font;
        com.killer560.hub.gui.PanelColours theme = cfg.colours();
        int textColor = theme.text();
        int bg = theme.panelBg();
        int border = theme.border();
        int activeBorder = theme.activeBorder();

        lastPanelBounds.clear();
        lastLabelBounds.clear();
        // Only panels inside the scrolled viewport are drawn or clickable (none through the scissor clip).
        int viewTop = (int) scrollOffset;
        int viewBottom = viewTop + viewportHeightLocal;

        ItemStack hoveredStack = null;

        for (PanelLayout p : layout) {
            if (p.y() + p.height() < viewTop || p.y() > viewBottom) continue;
            String key = p.key();
            // The rename box covers this panel: skip it (and its click bounds) so nothing paints over the box's text.
            if (key.equals(renamingKey)) continue;
            List<ItemStack> contents = p.contents();
            boolean active = key.equals(activeKey);
            int panelX = p.x();
            int panelY = p.y();
            int panelHeight = p.height();

            // Known but never opened: the whole rect is the click-to-open target, so it is not in lastLabelBounds (a
            // double-click's first click would open it); it is still renameable from the settings tab.
            if (contents == null) {
                graphics.fill(panelX, panelY, panelX + PANEL_WIDTH, panelY + panelHeight, bg);
                graphics.outline(panelX, panelY, PANEL_WIDTH, panelHeight, border);
                graphics.text(font, displayLabel(key, prefix) + " §7- Click to load", panelX + 3, panelY + 5, textColor,
                        theme.textShadow());
                lastPanelBounds.put(key, new int[]{panelX, panelY, PANEL_WIDTH, panelHeight});
                continue;
            }

            graphics.fill(panelX, panelY, panelX + PANEL_WIDTH, panelY + panelHeight, bg);
            graphics.outline(panelX, panelY, PANEL_WIDTH, panelHeight, active ? activeBorder : border);
            int labelHeight = font.lineHeight + 4;
            String label = displayLabel(key, prefix);
            // Amber keeps its gold "§6" active label exactly; Dark and Light color it with their own (non-orange) accent.
            if (active && theme.amber()) {
                graphics.text(font, "§6" + label, panelX + 3, panelY + 3, textColor);
            } else {
                graphics.text(font, label, panelX + 3, panelY + 3, active ? theme.activeBorder() : textColor, theme.textShadow());
            }
            // The label strip is the rename target only; click-to-open covers just the body below it.
            lastLabelBounds.put(key, new int[]{panelX, panelY, PANEL_WIDTH, labelHeight});
            lastPanelBounds.put(key, new int[]{panelX, panelY + labelHeight, PANEL_WIDTH, panelHeight - labelHeight});

            int rows = Math.max(1, (int) Math.ceil(contents.size() / 9.0));
            int gridY = panelY + font.lineHeight + 4;
            drawSlotCells(graphics, panelX + 2, gridY, rows, theme);
            boolean reclaimHit = false;
            int searchHit = key.equals(highlightKey) && highlightIndex >= 0 && highlightIndex < contents.size()
                    && System.currentTimeMillis() < highlightUntil ? highlightIndex : -1;
            Object realScreen = com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance());
            for (int i = 0; i < contents.size(); i++) {
                ItemStack stack = contents.get(i);
                if (stack == null || stack.isEmpty()) continue;
                // +1: the grid lines sit on each cell's boundary, so the 16x16 interior starts one pixel in.
                int slotX = panelX + (i % 9) * SLOT_SIZE + 2 + 1;
                int slotY = gridY + (i / 9) * SLOT_SIZE + 1;
                // One highlight per cell (util/SlotHighlights order): search hit, hovered row, reclaim, rarity.
                boolean over = i == searchHit || (active && com.killer560.hub.hud.RowHover.lit(realScreen, 9 + i));
                boolean reclaim = over ? StoragePages.gridMarks.matches(stack)
                        : StoragePages.gridMarks.highlight(graphics, stack, slotX, slotY);
                reclaimHit |= reclaim;
                com.killer560.hub.gui.ItemCell.draw(graphics, null, stack, slotX, slotY, 16, !over && !reclaim);
                graphics.itemDecorations(font, stack, slotX, slotY);

                // Every panel (the active one too) needs this tooltip: the real slot's hover is at its old invisible position.
                if (localMouseX >= slotX && localMouseX < slotX + 16
                        && localMouseY >= slotY && localMouseY < slotY + 16) {
                    hoveredStack = stack;
                }
            }

            if (reclaimHit) { // Auto Reclaim: this page holds an item to reclaim
                graphics.outline(panelX, panelY, PANEL_WIDTH, panelHeight, StoragePages.gridMarks.panelColor());
            }
            // A hovered value-list row (Chest Value): contents index i is menu slot 9 + i.
            for (int i = 0; active && i < contents.size(); i++) {
                if (i != searchHit && com.killer560.hub.hud.RowHover.lit(realScreen, 9 + i)) {
                    int accent = com.killer560.hub.gui.ThemeAccent.accent(0xFFFFAA00) & 0xFFFFFF;
                    com.killer560.hub.util.SlotBox.drawOver(graphics, panelX + (i % 9) * SLOT_SIZE + 3, gridY + (i / 9) * SLOT_SIZE + 1,
                            0x60000000 | accent, 0xFF000000 | accent, com.killer560.hub.util.SlotStyles.of(com.killer560.hub.util.SlotHighlights.Layer.ROW_HOVER));
                }
            }
            // The Storage Item Search hit; the real slot is hidden, so only the grid can outline it.
            if (searchHit >= 0) {
                int hx = panelX + (highlightIndex % 9) * SLOT_SIZE + 2;
                int hy = gridY + (highlightIndex / 9) * SLOT_SIZE;
                int hl = theme.highlightRgb();
                com.killer560.hub.util.BoxStyle hs = com.killer560.hub.util.SlotStyles.of(com.killer560.hub.util.SlotHighlights.Layer.STORAGE_SEARCH);
                if (hs.fill()) {
                    graphics.fill(hx + 1, hy + 1, hx + 17, hy + 17, com.killer560.hub.util.HighlightPulse.over(0xFF000000 | hl));
                }
                if (hs.outline()) {
                    graphics.outline(hx, hy, SLOT_SIZE, SLOT_SIZE, com.killer560.hub.util.HighlightPulse.edge(0xFF000000 | hl));
                    graphics.outline(hx - 1, hy - 1, SLOT_SIZE + 2, SLOT_SIZE + 2, com.killer560.hub.util.HighlightPulse.edge(0xFF000000 | hl));
                }
            }
        }

        if (hoveredStack != null) {
            // Real screen mouse coordinates: the tooltip renders later, outside this pose.
            StoragePages.itemTooltip.draw(graphics, font, hoveredStack, realMouseX, realMouseY);
        }
    }

    /** Draws the 9-wide item-cell grid (cell background and dividing lines). */
    private static void drawSlotCells(GuiGraphicsExtractor graphics, int x, int y, int rows, com.killer560.hub.gui.PanelColours theme) {
        int cellBg = theme.cellBg();
        int cellLine = theme.cellLine();
        int w = 9 * SLOT_SIZE;
        int h = rows * SLOT_SIZE;
        graphics.fill(x, y, x + w, y + h, cellBg);
        for (int col = 0; col <= 9; col++) {
            int lx = x + col * SLOT_SIZE;
            graphics.fill(lx, y, lx + 1, y + h, cellLine);
        }
        for (int row = 0; row <= rows; row++) {
            int ly = y + row * SLOT_SIZE;
            graphics.fill(x, ly, x + w, ly + 1, cellLine);
        }
    }

    /** The mixin's mouse-click hook: a click on a non-active page's panel sends the command to open it; one on the active
     *  panel goes to the real container slot by index ({@link #handleActivePanelClick}). */
    public static boolean handleClick(AbstractContainerScreen<?> screen, double mouseX, double mouseY,
                                       String activeKey, int button, boolean shiftDown) {
        // The side buttons are outside the viewport: test them before its rejection and the empty-grid guard.
        if (handleSideButtonClick(mouseX, mouseY)) return true;
        if (lastPos == null || lastPanelBounds.isEmpty()) return false;
        // Reject clicks outside the clipped viewport: scrolled content below it would still hit a panel nothing is drawn on.
        if (mouseX < lastPos[0] || mouseX > lastPos[0] + lastViewportWidthPx
                || mouseY < lastPos[1] || mouseY > lastPos[1] + lastViewportHeightPx) {
            return false;
        }
        double localX = (mouseX - lastPos[0]) / lastScale;
        double localY = (mouseY - lastPos[1]) / lastScale + scrollOffset;
        for (Map.Entry<String, int[]> entry : lastPanelBounds.entrySet()) {
            String key = entry.getKey();
            int[] bounds = entry.getValue();
            if (localX < bounds[0] || localX > bounds[0] + bounds[2] || localY < bounds[1] || localY > bounds[1] + bounds[3]) {
                continue;
            }
            if (key.equals(activeKey)) return handleActivePanelClick(screen, bounds, localX, localY, button, shiftDown);
            sendOpenCommand(key);
            return true;
        }
        return false;
    }

    /** Redirects a click on the active panel's item area (its {@code bounds}, from {@link #renderGrid}) to the real slot
     *  by index; indices skip the 9 chrome slots, as {@link #captureIfChanged} does. */
    private static boolean handleActivePanelClick(AbstractContainerScreen<?> screen, int[] bounds,
                                                    double localX, double localY, int button, boolean shiftDown) {
        int col = (int) ((localX - bounds[0] - 2) / SLOT_SIZE);
        int row = (int) ((localY - bounds[1]) / SLOT_SIZE);
        List<Slot> slots = screen.getMenu().slots;
        int realIndex = 9 + row * 9 + col;
        if (col < 0 || col >= 9 || realIndex < 9 || realIndex >= slots.size()) return false;
        Slot slot = slots.get(realIndex);
        ContainerInput clickType = shiftDown ? ContainerInput.QUICK_MOVE : ContainerInput.PICKUP;
        ((SlotClickInvoker) (Object) screen).killer560smod$slotClicked(slot, slot.index, button, clickType);
        return true;
    }

    private static void sendOpenCommand(String key) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.player.connection == null) return;
        String prefix = accountProfilePrefix();
        String local = key.substring(prefix.length() + 1);
        if (local.startsWith("enderchest_")) {
            client.player.connection.sendCommand("enderchest " + local.substring("enderchest_".length()));
        } else if (local.startsWith("backpack_")) {
            client.player.connection.sendCommand("backpack " + local.substring("backpack_".length()));
        }
    }

    /** The player's custom name for this storage, else {@link #defaultLabelFor}. */
    private static String displayLabel(String key, String prefix) {
        String custom = StorageOverlayConfig.getInstance().getCustomName(key);
        return custom != null ? custom : defaultLabelFor(key, prefix);
    }

}
