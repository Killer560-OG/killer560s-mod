package com.killer560.hub.util;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.StringDecomposer;

import java.util.ArrayList;
import java.util.List;

/**
 * Keeps the mod's own titles and subtitles within {@link #MAX_WIDTH} of the screen: a long one is drawn as centered lines
 * (title upward, subtitle downward), shrunk only if the lines would not fit the height. Server titles are left alone.
 */
public final class TitleWrap {

    private static final float MAX_WIDTH = 0.6f;
    /** GUI pixels kept clear under the subtitle for the hotbar and action bar. */
    private static final int BOTTOM_MARGIN = 45;

    private static final Block TITLE = new Block(false);
    private static final Block SUBTITLE = new Block(true);

    private TitleWrap() {
    }

    /** Marks a text the mod is about to show as its own title or subtitle. */
    public static void own(Component text, boolean subtitle) {
        (subtitle ? SUBTITLE : TITLE).own = text;
    }

    /** Draws {@code text} wrapped; false when it is not the mod's or fits on one line, so vanilla draws it. */
    public static boolean draw(GuiGraphicsExtractor g, Font font, Component text, int color) {
        Block b = text == SUBTITLE.own ? SUBTITLE : text == TITLE.own ? TITLE : null;
        if (b == null) {
            return false;
        }
        b.layout(font, text, g.guiWidth(), g.guiHeight());
        if (b.lines.size() < 2) {
            return false;
        }
        // The pose is at vanilla's title (x4) or subtitle (x2) scale, origin at the screen center.
        int anchor = b.subtitle ? 5 : -1;
        g.pose().pushMatrix();
        g.pose().translate(0, anchor);
        g.pose().scale(b.shrink, b.shrink);
        g.pose().translate(0, -anchor);
        for (int i = 0; i < b.lines.size(); i++) {
            int width = font.width(b.lines.get(i));
            int y = b.subtitle ? 5 + i * 10 : -10 - (b.lines.size() - 1 - i) * 10;
            g.textWithBackdrop(font, b.lines.get(i), -width / 2, y, width, color);
        }
        g.pose().popMatrix();
        return true;
    }

    /** For the testkit: line count of the last layout. */
    public static int lines(boolean subtitle) {
        return (subtitle ? SUBTITLE : TITLE).lines.size();
    }

    /** For the testkit: widest line of the last layout, in GUI pixels. */
    public static float widestLine(Font font, boolean subtitle) {
        Block b = subtitle ? SUBTITLE : TITLE;
        float widest = 0;
        for (Component line : b.lines) {
            widest = Math.max(widest, font.width(line) * b.shrink * (subtitle ? 2 : 4));
        }
        return widest;
    }

    /** For the testkit: height the last layout takes from its anchor, in GUI pixels. */
    public static float height(boolean subtitle) {
        Block b = subtitle ? SUBTITLE : TITLE;
        return b.lines.size() * 10 * b.shrink * (subtitle ? 2 : 4);
    }

    private static final class Block {
        final boolean subtitle;
        Component own;
        List<Component> lines = List.of();
        float shrink = 1;
        private Component laidOut;
        private int forWidth;
        private int forHeight;

        Block(boolean subtitle) {
            this.subtitle = subtitle;
        }

        void layout(Font font, Component text, int guiWidth, int guiHeight) {
            if (text == laidOut && guiWidth == forWidth && guiHeight == forHeight) {
                return;
            }
            laidOut = text;
            forWidth = guiWidth;
            forHeight = guiHeight;
            // Section-sign codes become real styles first, so a continuation line keeps its color.
            MutableComponent flat = Component.empty();
            StringDecomposer.iterateFormatted(text, Style.EMPTY, (i, style, cp) -> {
                flat.append(Component.literal(Character.toString(cp)).withStyle(style));
                return true;
            });
            int scale = subtitle ? 2 : 4;
            float room = guiHeight / 2f - (subtitle ? BOTTOM_MARGIN : 4);
            for (shrink = 1; ; shrink *= 0.85f) {
                lines = split(font, flat, (int) (guiWidth * MAX_WIDTH / (scale * shrink)));
                if (lines.size() < 2 || (lines.size() * 10 + 5) * scale * shrink <= room || shrink < 0.3f) {
                    return;
                }
            }
        }

        private static List<Component> split(Font font, Component text, int width) {
            List<Component> out = new ArrayList<>();
            for (var part : font.getSplitter().splitLines(text, width, Style.EMPTY)) {
                MutableComponent line = Component.empty();
                part.visit((style, s) -> {
                    line.append(Component.literal(s).withStyle(style));
                    return java.util.Optional.empty();
                }, Style.EMPTY);
                out.add(line);
            }
            return out;
        }
    }
}
