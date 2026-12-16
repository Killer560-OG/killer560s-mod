package com.killer560.hub.util;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** A filled 16x16 slot with a 1 px border inside it (the commission menu and the compactor preview highlights). */
public final class SlotBox {

    private SlotBox() {
    }

    /** Behind the item, pulsing. */
    public static void draw(GuiGraphicsExtractor graphics, int x, int y, int fill, int border) {
        draw(graphics, x, y, fill, border, BoxStyle.FILL_OUTLINE);
    }

    public static void draw(GuiGraphicsExtractor graphics, int x, int y, int fill, int border, BoxStyle style) {
        box(graphics, x, y, HighlightPulse.fill(fill), HighlightPulse.edge(border), style);
    }

    /** The same on top of an item already drawn. */
    public static void drawOver(GuiGraphicsExtractor graphics, int x, int y, int fill, int border, BoxStyle style) {
        box(graphics, x, y, HighlightPulse.over(fill), HighlightPulse.edge(border), style);
    }

    /** Steady, no pulse. */
    public static void flat(GuiGraphicsExtractor graphics, int x, int y, int fill, int border, BoxStyle style) {
        box(graphics, x, y, fill, border, style);
    }

    private static void box(GuiGraphicsExtractor graphics, int x, int y, int fill, int border, BoxStyle style) {
        if (style.fill()) {
            graphics.fill(x, y, x + 16, y + 16, fill);
        }
        if (style.outline()) {
            graphics.fill(x, y, x + 16, y + 1, border);
            graphics.fill(x, y + 15, x + 16, y + 16, border);
            graphics.fill(x, y + 1, x + 1, y + 15, border);
            graphics.fill(x + 15, y + 1, x + 16, y + 15, border);
        }
    }
}
