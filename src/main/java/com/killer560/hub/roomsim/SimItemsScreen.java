package com.killer560.hub.roomsim;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.util.HighlightPulse;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * The sim's toolkit as a grid of item icons in a bordered panel, like Skyblock's storage menus; the items come from
 * {@link SimItems}.
 */
public final class SimItemsScreen extends WindowScreen {

    /** The Theme setting this screen follows (ScreenThemes; "Theme Default" = the menu's theme). */
    public static final String THEME_ID = "sim";

    /** Nine across, the width of a hotbar. */
    private static final int COLUMNS = 9;
    private static final int CELL = 26;
    private static final int STEP = CELL + GAP;

    private final List<SimItems.Entry> entries = new ArrayList<>();
    private final List<ItemStack> icons = new ArrayList<>();
    /** The first cell's corner as last drawn: it moves with the scroll. */
    private int gridX;
    private int gridY;

    private final Page grid = new Page() {
        @Override
        protected int drawPage(GuiGraphicsExtractor g, int x, int y, int w) {
            gridX = x + (w - COLUMNS * STEP + GAP) / 2;
            gridY = y;
            int hovered = cellAt(mouseX, mouseY);
            say(hovered < 0 ? "Click an item to take one" : entries.get(hovered).displayName(), hovered < 0 ? MenuStyle.DIM : MenuStyle.TXT);
            GuiRects r = GuiRects.begin(g);
            for (int i = 0; i < entries.size(); i++) {
                int cx = gridX + i % COLUMNS * STEP;
                int cy = gridY + i / COLUMNS * STEP;
                if (i == hovered) {
                    ScreenChrome.card(r, cx, cy, CELL, CELL, true, false);
                    r.outline(cx - 1, cy - 1, CELL + 2, CELL + 2, HighlightPulse.edge(MenuStyle.OR));
                } else if (inView(cy, CELL)) {
                    MenuStyle.well(r, cx, cy, CELL, CELL, MenuStyle.WELL);
                }
            }
            r.submit();
            for (int i = 0; i < entries.size(); i++) {
                int cy = gridY + i / COLUMNS * STEP;
                if (inView(cy, CELL)) {
                    g.item(icons.get(i), gridX + i % COLUMNS * STEP + (CELL - 16) / 2, cy + (CELL - 16) / 2);
                }
            }
            return rows() * STEP - GAP;
        }
    };

    public SimItemsScreen(Screen parent) {
        super("Sim Items", parent, COLUMNS * STEP - GAP + 4 * PAD, 0);
    }

    private int rows() {
        return Math.max(1, (entries.size() + COLUMNS - 1) / COLUMNS);
    }

    @Override
    protected void fit() {
        entries.clear();
        icons.clear();
        for (SimItems.Entry e : SimItems.entries()) {
            entries.add(e);
            icons.add(SimItems.build(e.skyblockId()));
        }
        maxH = CONTENT_Y + rows() * STEP - GAP + 2 * PAD + GAP + CONTROL_H + PAD;
    }

    @Override
    protected void build() {
        primary("Give me everything", null, right - 120, footer(CONTROL_H), 120, () -> SimItems.giveEverything(this.minecraft));
        grid.place(left, top, inner, bottom - top);
    }

    /** The item under the mouse, or -1; the gap between two cells takes no click. */
    private int cellAt(double mx, double my) {
        int col = (int) Math.floor((mx - gridX) / STEP);
        int row = (int) Math.floor((my - gridY) / STEP);
        int i = row * COLUMNS + col;
        return my < top || my >= bottom || col < 0 || col >= COLUMNS || row < 0 || i >= entries.size()
                || mx >= gridX + col * STEP + CELL || my >= gridY + row * STEP + CELL ? -1 : i;
    }

    /** Gives one and stays open (kitting out a hotbar is nine picks). */
    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        int i = cellAt(event.x(), event.y());
        if (i >= 0) {
            SimItems.give(this.minecraft, entries.get(i).skyblockId());
        }
        return i >= 0;
    }

    @Override
    public String themeId() {
        return THEME_ID;
    }
}
