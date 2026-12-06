package com.killer560.hub.util;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** A filled 16x16 slot with a 1 px border inside it (the commission menu and the compactor preview highlights). */
public final class SlotBox {

    private SlotBox() {
    }

    public static void draw(GuiGraphicsExtractor graphics, int x, int y, int fill, int border) {
        graphics.fill(x, y, x + 16, y + 16, fill);
        graphics.fill(x, y, x + 16, y + 1, border);
        graphics.fill(x, y + 15, x + 16, y + 16, border);
        graphics.fill(x, y + 1, x + 1, y + 15, border);
        graphics.fill(x + 15, y + 1, x + 16, y + 15, border);
    }
}
