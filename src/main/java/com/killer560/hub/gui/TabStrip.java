package com.killer560.hub.gui;

import com.killer560.hub.hud.GuiRects;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Folder tabs spread evenly along a baseline (the Auction House and Bazaar headers). Idle tabs are filled and sit lower;
 * the selected one has no fill and no bottom edge, so it opens into whatever is drawn under it (a picture theme too).
 */
public final class TabStrip {

    public record Colors(int idleFill, int hoverFill, int edge, int selEdge, int accent) {
    }

    private TabStrip() {
    }

    /** Widths of {@code n} tabs sharing {@code w} with {@code gap} between them; the remainder goes to the first ones. */
    public static int[] widths(int w, int n, int gap) {
        int[] out = new int[Math.max(0, n)];
        if (n <= 0) {
            return out;
        }
        int room = Math.max(0, w - gap * (n - 1));
        for (int i = 0; i < n; i++) {
            out[i] = room / n + (i < room % n ? 1 : 0);
        }
        return out;
    }

    /** One tab from {@code y} down to the baseline at {@code y + h}. */
    public static void tab(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean selected, boolean hover, Colors c) {
        if (selected) {
            g.fill(x + 1, y, x + w - 1, y + 2, c.accent());
            g.fill(x, y + 1, x + 1, y + h + 1, c.selEdge());
            g.fill(x + w - 1, y + 1, x + w, y + h + 1, c.selEdge());
            return;
        }
        int top = y + 2;
        g.fill(x + 1, top + 1, x + w - 1, y + h, hover ? c.hoverFill() : c.idleFill());
        g.fill(x + 1, top, x + w - 1, top + 1, hover ? c.selEdge() : c.edge());
        g.fill(x, top + 1, x + 1, y + h, c.edge());
        g.fill(x + w - 1, top + 1, x + w, y + h, c.edge());
    }

    /** The line the tabs stand on, left open under the selected tab ({@code selW <= 0}: none selected). */
    public static void baseline(GuiGraphicsExtractor g, int x0, int x1, int y, int selX, int selW, boolean bevel, int color) {
        if (selW <= 0) {
            line(g, x0, x1, y, bevel, color);
            return;
        }
        line(g, x0, selX + 1, y, bevel, color);
        line(g, selX + selW - 1, x1, y, bevel, color);
    }

    private static void line(GuiGraphicsExtractor g, int x0, int x1, int y, boolean bevel, int color) {
        if (x1 <= x0) {
            return;
        }
        if (bevel) {
            GuiRects r = GuiRects.begin(g);
            MenuStyle.separator(r, x0, x1, y);
            r.submit();
        } else {
            g.fill(x0, y, x1, y + 1, color);
        }
    }
}
