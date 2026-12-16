package com.killer560.hub.roomsim;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.hud.GuiRects;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/**
 * The sim's toolkit as a grid of item icons in a bordered panel, like Skyblock's storage menus; the items come from
 * {@link SimItems}.
 */
public final class SimItemsScreen extends Screen implements MenuThemedScreen {

    /** The Theme setting this screen follows (ScreenThemes; "Theme Default" = the menu's theme). */
    public static final String THEME_ID = "sim";

    @Override
    public String themeId() { return THEME_ID; }

    /** {x, y, w, h} of the themed panel as last drawn (the testkit samples it). */
    private int[] themedBounds = new int[4];

    @Override
    public int[] themedPanelBounds() { return themedBounds.clone(); }

    /** Nine across, the width of a hotbar. */
    private static final int COLUMNS = 9;

    /** Cell size and spacing: an 18px inventory slot with a 4px gutter. */
    private static final int CELL = 26;
    private static final int PAD = 4;

    /** Room for the title bar above the grid. */
    private static final int HEADER = 34;

    /** Room under the grid for the hovered name and the button, each on its own line. */
    private static final int FOOTER = 56;

    private final Screen parent;
    private final List<SimItems.Entry> entries = new ArrayList<>();
    private final List<ItemStack> icons = new ArrayList<>();

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int gridX;
    private int gridY;
    private int hovered = -1;
    /** Grid rows shown at once (all of them unless the window is short) and the first one shown. */
    private int visRows;
    private int totalRows;
    private int scroll;
    private final com.killer560.hub.gui.DragScrollbar bar = new com.killer560.hub.gui.DragScrollbar(5);

    public SimItemsScreen(Screen parent) {
        super(Component.literal("Sim Items"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        entries.clear();
        icons.clear();
        for (SimItems.Entry e : SimItems.entries()) {
            entries.add(e);
            icons.add(SimItems.build(e.skyblockId()));
        }
        totalRows = Math.max(1, (entries.size() + COLUMNS - 1) / COLUMNS);
        visRows = Math.max(1, Math.min(totalRows, (this.height - 8 - HEADER - FOOTER + PAD) / (CELL + PAD)));
        int rows = visRows;
        scroll = Math.max(0, Math.min(scroll, totalRows - visRows));
        int gridW = COLUMNS * CELL + (COLUMNS - 1) * PAD;
        int gridH = rows * CELL + (rows - 1) * PAD;
        panelW = gridW + 24;
        panelH = HEADER + gridH + FOOTER;
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        gridX = panelX + 12;
        gridY = panelY + HEADER;
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event,
                                boolean doubleClick) {
        if (bar.press(event.x(), event.y())) {
            scroll = bar.value();
            return true;
        }
        int idx = cellAt(event.x(), event.y());
        if (idx >= 0 && idx < entries.size()) {
            // Gives one and stays open (kitting out a hotbar is nine picks).
            SimItems.give(this.minecraft, entries.get(idx).skyblockId());
            return true;
        }
        if (isOverGiveAll(event.x(), event.y())) {
            SimItems.giveEverything(this.minecraft);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
        if (bar.drag(event.y())) {
            scroll = bar.value();
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        return bar.release() || super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        scroll = Math.max(0, Math.min(totalRows - visRows, scroll - (int) Math.signum(sy)));
        return true;
    }

    @Override
    public void onClose() { McCompat.setScreen(this.minecraft, parent); }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        // The menu theme: panel, header bar, recessed slots (the hovered one a raised card with the accent ring), raised button.
        ScreenChrome.backdrop(g, this.width, this.height);
        themedBounds = new int[]{panelX, panelY, panelW, panelH};
        ScreenChrome.frame(g, panelX, panelY, panelW, panelH);
        ScreenChrome.headerBar(g, panelX, panelY, panelW);
        ScreenChrome.title(g, "SIM ITEMS", panelX + 10, panelY + 11, false);

        hovered = cellAt(mouseX, mouseY);
        GuiRects r = GuiRects.begin(g);
        int first = scroll * COLUMNS;
        int last = Math.min(entries.size(), first + visRows * COLUMNS);
        for (int i = first; i < last; i++) {
            int cx = gridX + (i % COLUMNS) * (CELL + PAD);
            int cy = gridY + (i / COLUMNS - scroll) * (CELL + PAD);
            if (i == hovered) {
                ScreenChrome.card(r, cx, cy, CELL, CELL, true, false);
                r.outline(cx - 1, cy - 1, CELL + 2, CELL + 2, com.killer560.hub.util.HighlightPulse.edge(MenuStyle.OR));
            } else {
                MenuStyle.well(r, cx, cy, CELL, CELL, MenuStyle.WELL);
            }
        }
        int allY = panelY + panelH - 28;
        boolean overAll = isOverGiveAll(mouseX, mouseY);
        MenuStyle.raisedButton(r, panelX + 11, allY + 1, panelW - 22, 16, overAll, false);
        r.submit();
        for (int i = first; i < last; i++) {
            int cx = gridX + (i % COLUMNS) * (CELL + PAD);
            int cy = gridY + (i / COLUMNS - scroll) * (CELL + PAD);
            // centered (an item icon is 16px)
            g.item(icons.get(i), cx + (CELL - 16) / 2, cy + (CELL - 16) / 2);
        }
        bar.frame(mouseX, mouseY);
        bar.draw(g, 0, panelX + panelW - 3, gridY, visRows * (CELL + PAD) - PAD, scroll, totalRows, visRows);
        ScreenChrome.centered(g, "Give me everything", panelX + panelW / 2, allY + 5, overAll ? MenuStyle.OR_HOVER : MenuStyle.OR);

        // The name under the grid, not a tooltip that would cover the neighboring items.
        String label = hovered >= 0 && hovered < entries.size()
                ? entries.get(hovered).displayName()
                : "Click an item to take one";
        // its own line between the grid and the button
        ScreenChrome.centered(g, label, panelX + panelW / 2, panelY + panelH - FOOTER + 6, hovered >= 0 ? MenuStyle.TXT : MenuStyle.DIM);
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    private boolean isOverGiveAll(double mx, double my) {
        int allY = panelY + panelH - 28;
        return mx >= panelX + 10 && mx <= panelX + panelW - 10 && my >= allY && my <= allY + 18;
    }

    /** Which cell a point is over, or -1. */
    private int cellAt(double mx, double my) {
        if (mx < gridX || my < gridY) return -1;
        int col = (int) ((mx - gridX) / (double) (CELL + PAD));
        int row = (int) ((my - gridY) / (double) (CELL + PAD));
        if (col < 0 || col >= COLUMNS || row < 0 || row >= visRows) return -1;
        row += scroll;
        // a click on the gap between cells does nothing
        double inX = (mx - gridX) % (CELL + PAD);
        double inY = (my - gridY) % (CELL + PAD);
        if (inX > CELL || inY > CELL) return -1;
        int idx = row * COLUMNS + col;
        return idx < entries.size() ? idx : -1;
    }
}
