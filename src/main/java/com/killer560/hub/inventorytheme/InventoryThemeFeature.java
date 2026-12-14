package com.killer560.hub.inventorytheme;

import com.killer560.hub.cheatutils.CheatUtils;
import com.killer560.hub.inventorytheme.mixin.InventoryThemeGeometryAccessor;
import com.killer560.hub.inventorytheme.mixin.InventoryThemeImageButtonSpritesAccessor;
import com.killer560.hub.storageoverlay.StoragePages;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

/**
 * Re-skins the vanilla chest and player-inventory GUI to match the mod's theme instead of Minecraft's stone texture.
 * <p>
 * Every mixin that hooks this feature is a HEAD-level cancel-and-redraw of a single narrow vanilla method
 * (background, one slot backdrop, one hover highlight, or the title label) on exactly two screen classes:
 * {@link ContainerScreen} (every generic chest-style menu, which is what Hypixel's menus are) and
 * {@link InventoryScreen}. No other container screen type is touched.
 * <p>
 * Draws strictly at/before the vanilla background and slot-render phase, never in {@code extractRenderState}'s
 * TAIL, where Storage Overlay, Item Browser and Inventory Search draw, so this work always ends up underneath
 * theirs. {@link #isOwnedByStorageOverlay} is the one case (Storage Overlay hides the same
 * {@code extractBackground}/{@code extractSlot} calls) where this feature stands down entirely.
 * <p>
 * The recipe book initializes its {@code visible} field from the player's saved book state, and
 * {@code AbstractRecipeBookScreen#extractRenderState} draws only the flat background when
 * {@code recipeBookComponent.isVisible() && widthTooNarrow}: the real slot grid vanishes on a narrow window.
 * {@link com.killer560.hub.inventorytheme.mixin.InventoryThemeRecipeBookVisibilityMixin} forces {@code isVisible()}
 * false so the caller always takes the normal path; {@link #register()} hides the button.
 * <p>
 * {@link #drawSlotBackdrop}/{@link #drawSlotHighlight} draw slot-local: {@code extractContents} has already
 * translated the pose by leftPos/topPos, and adding them again put every square at twice the panel's offset.
 */
public final class InventoryThemeFeature {

    // Panel and slot colors come from the theme (PanelTheme) or the Slot Color setting.

    private static final int SLOT_SIZE = 18;

    private InventoryThemeFeature() {
    }

    /** Hides the recipe book button in the custom inventory: the one event-based hook this feature needs, since the
     *  button is not reachable through the extract-method mixins. Same {@code ScreenEvents.AFTER_INIT} +
     *  sprite-identity technique as {@code ObjectHiderFeature}'s "Hide Recipe Book Button" (see
     *  {@link InventoryThemeImageButtonSpritesAccessor}). */
    public static void register() {
        ScreenEvents.AFTER_INIT.register(InventoryThemeFeature::onScreenInit);
    }

    private static void onScreenInit(Minecraft client, Screen screen, int scaledWidth, int scaledHeight) {
        if (!shouldTheme(screen)) {
            return;
        }
        for (AbstractWidget widget : Screens.getWidgets(screen)) {
            if (widget instanceof ImageButton button
                    && ((InventoryThemeImageButtonSpritesAccessor) button).killer560smod$getSprites()
                            == RecipeBookComponent.RECIPE_BUTTON_SPRITES) {
                button.visible = false;
            }
        }
    }

    /** @return whether {@code screen} is one of the two in-scope screen types, the feature is on, and
     *  (if scoped to Hypixel) the player is actually on hypixel.net/p3sim.net right now. */
    public static boolean shouldTheme(Screen screen) {
        if (screen == null) {
            return false;
        }
        if (!(screen instanceof ContainerScreen) && !(screen instanceof InventoryScreen)) {
            return false;
        }
        if ((com.killer560.hub.modules.Modules.installed("leapmenu")
                && com.killer560.hub.spiritleap.SpiritLeapOverlayFeature.isHiding(screen))) {
            return false; // the leap menu draws its own panel; a themed chest panel and title behind it show through
        }
        InventoryThemeConfig cfg = InventoryThemeConfig.getInstance();
        if (!cfg.isEnabled()) {
            return false;
        }
        // A terminal under the Terminal Solver's Custom GUI is that feature's screen: it hides the background, labels and
        // slots and draws its own panel, so the theme stands down rather than draw a chest panel behind it.
        if (com.killer560.hub.terminals.TerminalSolverFeature.shouldHideBackgroundAndLabels()) {
            return false;
        }
        return !cfg.isHypixelOnly() || CheatUtils.isOnDungeonServer(Minecraft.getInstance());
    }

    /** Storage Overlay already fully re-skins its tracked Ender Chest/Backpack screens, and cancels the same vanilla
     *  calls ({@code ContainerScreen.extractBackground}/{@code AbstractContainerScreen.extractSlot}) for those
     *  titles, so this feature stands down on any screen it owns rather than race it in mixin order. */
    public static boolean isOwnedByStorageOverlay(String title) {
        return StoragePages.overlayHides(title);
    }

    /** {@link #isOwnedByStorageOverlay(String)} for a screen's title, without flattening it for every slot. */
    public static boolean isOwnedByStorageOverlay(net.minecraft.network.chat.Component title) {
        return StoragePages.overlayHides(title);
    }

    /** True for the player's real offhand slot (container index {@link Inventory#SLOT_OFFHAND}) in an in-scope screen. */
    public static boolean isOffhandSlot(Slot slot) {
        return slot.container instanceof Inventory && slot.getContainerSlot() == Inventory.SLOT_OFFHAND;
    }

    private static int leftPos(AbstractContainerScreen<?> screen) {
        return ((InventoryThemeGeometryAccessor) screen).killer560smod$getLeftPos();
    }

    private static int topPos(AbstractContainerScreen<?> screen) {
        return ((InventoryThemeGeometryAccessor) screen).killer560smod$getTopPos();
    }

    private static int imageWidth(AbstractContainerScreen<?> screen) {
        return ((InventoryThemeGeometryAccessor) screen).killer560smod$getImageWidth();
    }

    private static int imageHeight(AbstractContainerScreen<?> screen) {
        return ((InventoryThemeGeometryAccessor) screen).killer560smod$getImageHeight();
    }

    /**
     * The panel, in vanilla's own shape: a 1-unit outline with its corners cut, a 2-unit raised bevel - light along the
     * top and left, dark along the bottom and right - and the fill, in the preset's colors ({@link InventoryPalette}),
     * drawn procedurally. The player inventory also gets the sunken player-model window and the crafting arrow.
     * Opaque in every preset. GUI units, pixel-exact.
     */
    public static void drawBackground(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen) {
        int x0 = leftPos(screen);
        int y0 = topPos(screen);
        int w = imageWidth(screen);
        int h = imageHeight(screen);
        InventoryThemeConfig cfg = InventoryThemeConfig.getInstance();
        InventoryPalette p = cfg.getPalette();
        int alpha = 0xFF;
        PixelRects r = PixelRects.begin(graphics);
        try {
            panel(r, x0, y0, w, h, p, alpha);
            if (screen instanceof InventoryScreen) {
                // The player-model window (InventoryScreen.extractBackground passes leftPos+26..75, topPos+8..78 to
                // extractEntityInInventoryFollowsMouse): sunken like a slot, its fill vanilla's black.
                sunken(r, x0 + MODEL_X0 - 1, y0 + MODEL_Y0 - 1, x0 + MODEL_X1 + 1, y0 + MODEL_Y1 + 1, p.modelFill(), p);
                arrow(r, x0 + 135, y0 + 29, p.arrow());
            }
        } finally {
            r.submit();
        }
    }

    /** The player-model window's inside, in units from leftPos/topPos (vanilla's own model box). */
    public static final int MODEL_X0 = 26;
    public static final int MODEL_X1 = 75;
    public static final int MODEL_Y0 = 8;
    public static final int MODEL_Y1 = 78;

    /** One GUI-unit rectangle {@code (gx0,gy0)..(gx1,gy1)} in pixels. */
    static void box(PixelRects r, float gx0, float gy0, float gx1, float gy1, int argb) {
        r.fill(r.x(gx0), r.y(gy0), r.x(gx1), r.y(gy1), argb);
    }

    private static int withAlpha(int argb, int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (argb & 0xFFFFFF);
    }

    /** Vanilla's raised panel over {@code (x,y)..(x+w,y+h)}: outline with cut corners, light top-left / dark bottom-right
     *  bevel two units wide, the two meeting corners left in the fill color like vanilla's. */
    static void panel(PixelRects r, int x, int y, int w, int h, InventoryPalette p, int alpha) {
        int fill = withAlpha(p.panel(), alpha);
        int light = withAlpha(p.light(), alpha);
        int dark = withAlpha(p.dark(), alpha);
        int border = withAlpha(p.border(), alpha);
        box(r, x + 1, y + 1, x + w - 1, y + h - 1, fill);
        // outline: four edges stopping short of the corners, plus one pixel stepping each corner in
        box(r, x + 2, y, x + w - 2, y + 1, border);
        box(r, x + 2, y + h - 1, x + w - 2, y + h, border);
        box(r, x, y + 2, x + 1, y + h - 2, border);
        box(r, x + w - 1, y + 2, x + w, y + h - 2, border);
        box(r, x + 1, y + 1, x + 2, y + 2, border);
        box(r, x + w - 2, y + 1, x + w - 1, y + 2, border);
        box(r, x + 1, y + h - 2, x + 2, y + h - 1, border);
        box(r, x + w - 2, y + h - 2, x + w - 1, y + h - 1, border);
        // raised bevel
        box(r, x + 2, y + 1, x + w - 3, y + 3, light);
        box(r, x + 1, y + 2, x + 3, y + h - 3, light);
        box(r, x + 3, y + h - 3, x + w - 2, y + h - 1, dark);
        box(r, x + w - 3, y + 3, x + w - 1, y + h - 2, dark);
    }

    /** Vanilla's sunken square over {@code (x0,y0)..(x1,y1)} (the outer edge): a one-unit dark line along the top and left,
     *  a light one along the bottom and right, the top-right and bottom-left corners in the fill, the inside filled. */
    static void sunken(PixelRects r, int x0, int y0, int x1, int y1, int fill, InventoryPalette p) {
        box(r, x0, y0, x1, y1, fill);
        box(r, x0, y0, x1 - 1, y0 + 1, p.slotDark());
        box(r, x0, y0 + 1, x0 + 1, y1 - 1, p.slotDark());
        box(r, x0 + 1, y1 - 1, x1, y1, p.slotLight());
        box(r, x1 - 1, y0 + 1, x1, y1 - 1, p.slotLight());
    }

    /** A slot's square over {@code (x0,y0)..(x1,y1)} (the outer edge): vanilla's {@link #sunken} bevel in Default, and in
     *  every other preset a one-unit outline in {@code slotLight} on all four sides, corners included, round the fill
     *  ({@link InventoryPalette#bevelSlots}). Inventory and hotbar slots both draw through here. */
    static void slotSquare(PixelRects r, int x0, int y0, int x1, int y1, int fill, InventoryPalette p) {
        if (p.bevelSlots()) {
            sunken(r, x0, y0, x1, y1, fill, p);
            return;
        }
        box(r, x0, y0, x1, y1, fill);
        box(r, x0, y0, x1, y0 + 1, p.slotLight());
        box(r, x0, y1 - 1, x1, y1, p.slotLight());
        box(r, x0, y0 + 1, x0 + 1, y1 - 1, p.slotLight());
        box(r, x1 - 1, y0 + 1, x1, y1 - 1, p.slotLight());
    }

    /** The crafting arrow (vanilla's sits at leftPos+135, topPos+29 in the player inventory): a shaft and a head. */
    private static void arrow(PixelRects r, int x, int y, int argb) {
        box(r, x, y + 4, x + 10, y + 8, argb);
        for (int k = 0; k < 7; k++) {
            box(r, x + 9 + k, y + k, x + 10 + k, y + 12 - k, argb);
        }
    }

    /** A slot's square, drawn immediately before vanilla draws its item (see {@code InventoryThemeSlotMixin}): vanilla's
     *  sunken 18-unit square around the 16-unit item at slot.x/slot.y, so the item fills its inside exactly. Slot-local
     *  coordinates - extractContents has already translated by leftPos/topPos (docs/LESSONS-GUI.md). One render-state
     *  element per slot (PixelRects). */
    public static void drawSlotBackdrop(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen, Slot slot) {
        drawSlotAt(graphics, slot.x, slot.y);
    }

    /** A themed slot square around the 16-unit item at {@code (x, y)} in the caller's pose. */
    public static void drawSlotAt(GuiGraphicsExtractor graphics, int x, int y) {
        InventoryPalette p = InventoryThemeConfig.getInstance().getPalette();
        PixelRects r = PixelRects.begin(graphics);
        try {
            slotSquare(r, x - 1, y - 1, x + SLOT_SIZE - 1, y + SLOT_SIZE - 1, p.slotFill(), p);
        } finally {
            r.submit();
        }
    }

    /**
     * The inside of a themed slot is exactly the item's 16-unit box, the same square the Item Rarity Background fills,
     * so there is nothing to widen. Kept so callers need not know which look is drawn. @return always false: the
     * caller draws its plain 16x16 square.
     */
    public static boolean fillSlotInner(GuiGraphicsExtractor graphics, int slotX, int slotY, int color, int ring) {
        return false;
    }

    /** No grid lines any more (the vanilla-shaped theme has none); 0 for the testkit's older line probes. */
    public static int lineShift(int t) {
        return 0;
    }

    /** The hover highlight over the hovered slot's inside (the item's 16-unit box), like vanilla's own white wash, in the
     *  palette's accent. Drawn once in place of vanilla's back and front passes ({@code InventoryThemeHighlightMixin}). */
    public static void drawSlotHighlight(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen, Slot hoveredSlot) {
        // Offhand is hidden below (InventoryThemeSlotMixin) - never draw a highlight over empty space.
        if (hoveredSlot == null || isOffhandSlot(hoveredSlot)) {
            return;
        }
        drawHighlightAt(graphics, hoveredSlot.x, hoveredSlot.y);
    }

    /** The themed hover wash over the 16-unit item box at {@code (x, y)} in the caller's pose. */
    public static void drawHighlightAt(GuiGraphicsExtractor graphics, int x, int y) {
        InventoryPalette p = InventoryThemeConfig.getInstance().getPalette();
        PixelRects r = PixelRects.begin(graphics);
        try {
            box(r, x, y, x + 16, y + 16, com.killer560.hub.util.HighlightPulse.over(withAlpha(p.accent(), 0x80)));
        } finally {
            r.submit();
        }
    }

    /** Replacement for vanilla's gray title label, drawn at the position vanilla computed ({@code titleLabelX/Y}, read via
     *  {@link InventoryThemeGeometryAccessor}); only the color changes. The separate "Inventory" sub-label is not drawn. */
    public static void drawLabels(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen) {
        InventoryThemeGeometryAccessor geo = (InventoryThemeGeometryAccessor) screen;
        Font font = screen.getFont();
        int colour = InventoryThemeConfig.getInstance().getPalette().text();
        graphics.text(font, screen.getTitle(), geo.killer560smod$getTitleLabelX(), geo.killer560smod$getTitleLabelY(), colour, false);
    }
}
