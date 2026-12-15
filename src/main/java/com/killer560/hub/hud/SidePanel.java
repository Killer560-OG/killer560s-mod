package com.killer560.hub.hud;

import com.killer560.hub.gui.ThemeAccent;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The frame and spacing shared by our panels beside containers: inner padding, a themed border, separators. */
public final class SidePanel {

    public static final int PAD = 8;
    /** Height a separator takes between two parts; the line sits in the middle of it. */
    public static final int RULE = 7;

    private SidePanel() {
    }

    public static void frame(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, 0xC0101010);
        g.outline(x, y, w, h, ThemeAccent.accent(0xFFCC6600));
    }

    /** A separator across the panel's inside, in a {@link #RULE} tall gap that starts at {@code top}. */
    public static void rule(GuiGraphicsExtractor g, int x, int top, int w) {
        g.fill(x + PAD, top + RULE / 2 - 1, x + w - PAD, top + RULE / 2, ThemeAccent.dim(0xFF553311));
    }
}
