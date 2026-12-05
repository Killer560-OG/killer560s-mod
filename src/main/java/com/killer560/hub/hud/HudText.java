package com.killer560.hub.hud;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;

import java.util.List;

/**
 * Measuring a HUD element's box from the text it draws. An element measures the SAME lines it draws, through here;
 * fixed guessed widths and heights left boxes off by more than three units for 20 elements.
 */
public final class HudText {

    /** One text row: the font's line height, glyphs plus the one-pixel gap under them. */
    public static final int ROW = 9;

    private HudText() {
    }

    /** Width of the widest non-null line: its advance, which ends one pixel past the last glyph (where a drop shadow
     *  lands, so a shadow adds nothing). */
    public static int width(String... lines) {
        Font font = Minecraft.getInstance().font;
        int w = 1;
        for (String line : lines) {
            if (line != null) {
                w = Math.max(w, font.width(line));
            }
        }
        return w;
    }

    public static int width(List<String> lines) {
        return width(lines.toArray(new String[0]));
    }

    /** Height of {@code rows} rows drawn {@code pitch} apart: the last row is only {@link #ROW} tall. */
    public static int height(int rows, int pitch) {
        return rows <= 0 ? ROW : (rows - 1) * pitch + ROW;
    }
}
