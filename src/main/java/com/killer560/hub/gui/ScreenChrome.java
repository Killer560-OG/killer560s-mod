package com.killer560.hub.gui;

import com.killer560.hub.hud.GuiRects;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.util.FormattedCharSequence;

/**
 * The mod menu's look for the mod's other screens (Profile Viewer, Friends List, Swap Accounts, ...): the same beveled
 * frame, header bar, recessed wells, cards, rows and raised buttons {@link ModScreen} draws, every color taken from
 * {@link MenuStyle} so all five themes (Amber, Dark, Light, Ocean, Custom) reach them. Call {@link #backdrop} (which
 * derives the palette) first each frame. Text goes through {@link #text}, which keeps it readable on the Light theme.
 */
public final class ScreenChrome {

    private ScreenChrome() {
    }

    /** Height of {@link #header}'s bar; it sits 4 units inside the frame, so content can start at {@code y + 30}. */
    public static final int HEADER_H = 22;
    /** Width of Back, the left end of a window's header bar. */
    public static final int BACK_W = 48;

    /** Derives the palette from the active theme and dims the whole screen behind the panel. */
    public static void backdrop(GuiGraphicsExtractor g, int w, int h) {
        MenuStyle.use();
        g.fill(0, 0, w, h, MenuStyle.BACKDROP);
    }

    /** The menu's outer panel: soft drop shadow, accent ring, beveled panel gradient. */
    public static void frame(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        MenuStyle.use();
        GuiRects r = GuiRects.begin(g);
        for (int i = 6; i >= 1; i--) {
            int a = 0x18 + (6 - i) * 0x10;
            r.fill(x - i, y - i + 4, x + w + i, y + h + i + 4, MenuStyle.shadow(a / 2));
        }
        r.outline(x - 1, y - 1, w + 2, h + 2, MenuStyle.FRAME_RING);
        MenuStyle.panel(r, x, y, w, h);
        r.fill(x + 1, y + 1, x + w - 1, y + 2, MenuStyle.HILITE_SOFT);
        r.submit();
    }

    /** The header bar of a window without Back (the sim's loading screen). */
    public static void header(GuiGraphicsExtractor g, int panelX, int panelY, int panelW, String title) {
        headerBar(g, panelX, panelY, panelW);
        title(g, title, panelX + 12, panelY + 4 + (HEADER_H - 8) / 2, false);
    }

    /** A window's header bar: Back is its left end ({@link SettingsButtonWidget#back} draws it), then the title, and a
     *  count or hint at the right. */
    public static void header(GuiGraphicsExtractor g, int panelX, int panelY, int panelW, String title, String note) {
        header(g, panelX, panelY, panelW, title, false, note, MenuStyle.DIM);
    }

    /** {@link #header} with the title in bold cheat red for a cheat-only window, and a note in its own color. */
    public static void header(GuiGraphicsExtractor g, int panelX, int panelY, int panelW, String title, boolean cheat,
                              String note, int noteColor) {
        headerBar(g, panelX, panelY, panelW);
        String head = headerTitle(title, panelW, cheat);
        title(g, head, panelX + 4 + BACK_W + 8, panelY + 4 + (HEADER_H - 8) / 2, cheat);
        String shown = headerNote(note, head, panelW, cheat);
        text(g, shown, panelX + panelW - 10 - MenuStyle.font().width(shown), panelY + 4 + (HEADER_H - 8) / 2, noteColor);
    }

    /** {@code title} as far as the header bar has room for it; a cheat title is bold, each letter a unit wider. */
    static String headerTitle(String title, int panelW, boolean cheat) {
        return MenuStyle.ellipsize(title, panelW - 24 - BACK_W - (cheat ? title.length() : 0));
    }

    /** {@code note} as far as the header bar has room for it beside {@code title}. */
    static String headerNote(String note, String title, int panelW, boolean cheat) {
        return MenuStyle.ellipsize(note, panelW - 32 - BACK_W - MenuStyle.font().width(title) - (cheat ? title.length() : 0));
    }

    /** A recessed well (a list's or a page's background). */
    public static void well(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        GuiRects r = GuiRects.begin(g);
        MenuStyle.well(r, x, y, w, h, MenuStyle.WELL);
        r.submit();
    }

    /** A raised card (a content box), lighter when hovered. */
    public static void card(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hover) {
        GuiRects r = GuiRects.begin(g);
        card(r, x, y, w, h, hover);
        r.submit();
    }

    public static void card(GuiRects r, int x, int y, int w, int h, boolean hover) {
        MenuStyle.bevel(r, x, y, w, h, hover ? MenuStyle.CARD_HOVER_TOP : MenuStyle.CARD_TOP,
                hover ? MenuStyle.CARD_HOVER_BOTTOM : MenuStyle.CARD_BOTTOM);
    }

    /**
     * One list row inside a well: the selected row gets the sidebar's selected look (accent gradient, accent strip on its
     * left), a hovered one a faint band, every other row a fainter stripe; a separator closes each row.
     */
    public static void row(GuiRects r, int x, int y, int w, int h, boolean hover, boolean selected, boolean stripe) {
        if (selected) {
            MenuStyle.hGradient(r, x, y, x + w, y + h - 1, MenuStyle.SEL_TOP, MenuStyle.SEL_BOTTOM, 6);
            r.fill(x, y, x + 2, y + h - 1, MenuStyle.OR);
        } else if (hover) {
            r.fill(x, y, x + w, y + h - 1, MenuStyle.alpha(MenuStyle.TXT, 0x16));
            r.fill(x, y, x + 2, y + h - 1, MenuStyle.OR2);
        } else if (stripe) {
            r.fill(x, y, x + w, y + h - 1, MenuStyle.alpha(MenuStyle.TXT, 0x07));
        }
        r.fill(x + 2, y + h - 1, x + w - 2, y + h, MenuStyle.alpha(MenuStyle.BLACK, MenuStyle.LIGHT ? 0x40 : 0x80));
    }

    /** A hand-drawn raised button (one that scrolls under a scissor, where a widget would not clip), label centered. */
    public static void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, boolean hover,
                              boolean selected) {
        GuiRects r = GuiRects.begin(g);
        MenuStyle.raisedButton(r, x + 1, y + 1, w - 2, h - 2, hover, selected);
        r.submit();
        String s = MenuStyle.ellipsize(label, w - 6);
        int c = selected || hover ? MenuStyle.OR_HOVER : MenuStyle.OR;
        text(g, s, x + (w - MenuStyle.font().width(s)) / 2, y + (h - 8) / 2, c);
    }

    /** A vertical scrollbar: recessed track and the accent thumb, the thumb's box given directly. */
    public static void scrollbar(GuiGraphicsExtractor g, int x, int y, int w, int h, int thumbY, int thumbH, boolean hot) {
        GuiRects r = GuiRects.begin(g);
        r.fill(x, y, x + w, y + h, MenuStyle.shadow(0x60));
        r.outline(x, y, w, h, MenuStyle.alpha(MenuStyle.BLACK, 0xA0));
        MenuStyle.glow(r, x + 1, thumbY, w - 2, thumbH, MenuStyle.OR, hot ? 0x40 : 0x20);
        MenuStyle.hGradient(r, x + 1, thumbY, x + w - 1, thumbY + thumbH, hot ? MenuStyle.OR_HOVER : MenuStyle.OR_LIGHT,
                MenuStyle.OR_DARK, Math.max(1, w - 2));
        r.fill(x + 1, thumbY, x + 2, thumbY + thumbH, 0x50FFFFFF);
        r.submit();
    }

    /** A progress bar: recessed track, the filled part in {@code fillColour} with a light top line. */
    public static void progress(GuiGraphicsExtractor g, int x, int y, int w, int h, double t, int fillColour) {
        GuiRects r = GuiRects.begin(g);
        r.fill(x, y, x + w, y + h, MenuStyle.TRACK);
        r.fill(x, y, x + w, y + 1, MenuStyle.shadow(0x70));
        int fw = (int) Math.round(w * Math.max(0, Math.min(1, t)));
        if (fw > 0) {
            r.gradient(x, y, x + fw, y + h, MenuStyle.mix(fillColour, 0xFFFFFFFF, MenuStyle.LIGHT ? 0.1f : 0.2f), fillColour);
        }
        r.submit();
    }

    /**
     * A color that stays readable on the panel: on a light theme a bright color (white, a rarity's yellow or aqua, the
     * old fixed palette's green) is darkened to about a third of white's luminance, keeping its hue. Dark themes keep it.
     */
    public static int readable(int argb) {
        if (!MenuStyle.LIGHT) {
            return argb;
        }
        float lum = MenuStyle.luminance(argb);
        return lum <= 0.55f ? argb : MenuStyle.shade(argb, 0.36f / lum);
    }

    /** Text in the theme: § colors swapped for readable partners and the base color darkened on Light; shadow only on
     *  dark themes. */
    public static void text(GuiGraphicsExtractor g, String s, int x, int y, int colour) {
        g.text(MenuStyle.font(), MenuStyle.LIGHT ? MenuStyle.lightReadable(s) : s, x, y, readable(colour),
                MenuStyle.TEXT_SHADOW);
    }

    public static void text(GuiGraphicsExtractor g, FormattedCharSequence s, int x, int y, int colour) {
        g.text(MenuStyle.font(), s, x, y, readable(colour), MenuStyle.TEXT_SHADOW);
    }

    /** {@link #text} centered on {@code cx}. */
    public static void centered(GuiGraphicsExtractor g, String s, int cx, int y, int colour) {
        text(g, s, cx - MenuStyle.font().width(s) / 2, y, colour);
    }

    // ---- sweep-b additions (profit, Croesus, Storage Search, Run Log, Inventory Sorter, Custom Items, Bazaar, AH) ----

    /** {@link #frame} with a drop shadow only 2 units deep, for the Bazaar and Auction House: their reskins keep a 4-8
     *  unit margin whose outer 6 units must stay pure backdrop over the hotbar at Auto Scale 1.125. */
    public static void frameTight(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        GuiRects r = GuiRects.begin(g);
        for (int i = 2; i >= 1; i--) {
            r.fill(x - i, y - i, x + w + i, y + h + i, MenuStyle.shadow((0x28 + (2 - i) * 0x18) / 2));
        }
        r.outline(x - 1, y - 1, w + 2, h + 2, MenuStyle.FRAME_RING);
        MenuStyle.panel(r, x, y, w, h);
        r.fill(x + 1, y + 1, x + w - 1, y + 2, MenuStyle.HILITE_SOFT);
        r.submit();
    }

    /** {@link #row(GuiRects, int, int, int, int, boolean, boolean, boolean)} as one element of its own. */
    public static void row(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hover, boolean selected,
            boolean stripe) {
        GuiRects r = GuiRects.begin(g);
        row(r, x, y, w, h, hover, selected, stripe);
        r.submit();
    }

    /** The accent scrollbar (4 wide at {@code x}) for a list scrolled {@code offset} of {@code max}, showing {@code view}. */
    public static void scrollbar(GuiGraphicsExtractor g, int x, int top, int height, int offset, int max, int view) {
        GuiRects r = GuiRects.begin(g);
        MenuStyle.scrollbar(r, x, top, height, offset, max, view);
        r.submit();
    }

    /** An item slot: a small recessed square; {@code selected} rings it in the accent, {@code hover} lightens it. */
    public static void slot(GuiGraphicsExtractor g, int x, int y, int size, boolean selected, boolean hover) {
        GuiRects r = GuiRects.begin(g);
        r.fill(x + 1, y + 1, x + size - 1, y + size - 1, selected ? MenuStyle.SEL_TOP : MenuStyle.WELL);
        r.outline(x, y, size, size, selected ? MenuStyle.OR : MenuStyle.BLACK);
        r.fill(x + 1, y + 1, x + size - 1, y + 2, MenuStyle.shadow(0x60));
        r.fill(x + 1, y + 2, x + 2, y + size - 1, MenuStyle.shadow(0x40));
        if (hover) {
            r.fill(x + 1, y + 1, x + size - 1, y + size - 1, com.killer560.hub.util.HighlightPulse.fill(MenuStyle.OR));
        }
        r.submit();
    }

    /** A card's colored stripe down its left edge (inside the outline). */
    public static void stripe(GuiGraphicsExtractor g, int x, int y, int h, int color) {
        g.fill(x + 1, y + 1, x + 3, y + h - 1, color);
    }

    /** A thin separator line across a panel. */
    public static void separator(GuiGraphicsExtractor g, int x0, int x1, int y) {
        GuiRects r = GuiRects.begin(g);
        MenuStyle.separator(r, x0, x1, y);
        r.submit();
    }

    /** A profit / "it worked" green that reads on the panel. */
    public static int good() {
        return MenuStyle.LIGHT ? 0xFF1E7A2E : 0xFF4ADE80;
    }

    /** A loss / error red that reads on the panel. */
    public static int bad() {
        return MenuStyle.LIGHT ? 0xFFB02A2A : 0xFFEF5555;
    }

    /** A § coded line made readable on the panel (Light swaps the pale codes for darker partners). */
    public static String readable(String raw) {
        return MenuStyle.LIGHT ? MenuStyle.lightReadable(raw) : raw;
    }

    /** Styled text (an item name in Hypixel's colors) made readable on the panel. */
    public static FormattedCharSequence readable(Component c) {
        FormattedCharSequence s = c.getVisualOrderText();
        if (!MenuStyle.LIGHT) {
            return s;
        }
        return sink -> s.accept((index, style, cp) -> {
            TextColor col = style.getColor();
            int rgb = col == null ? (MenuStyle.TXT & 0xFFFFFF) : col.getValue();
            int white = rgb == 0xFFFFFF ? MenuStyle.TXT : readable(0xFF000000 | rgb);
            Style dark = style.withColor(TextColor.fromRgb(white & 0xFFFFFF));
            return sink.accept(index, dark, cp);
        });
    }

    // ---- the pieces the sim / AP3 / editor screens add ------------------------------------

    /** A raised card; {@code selected} adds the accent glow and ring, a hover the dim accent ring. */
    public static void card(GuiRects r, int x, int y, int w, int h, boolean hover, boolean selected) {
        if (selected) {
            MenuStyle.glow(r, x, y, w, h, MenuStyle.OR, 0x50);
        }
        MenuStyle.dropShadow(r, x, y, w, h, 2);
        card(r, x, y, w, h, hover);
        if (selected || hover) {
            r.outline(x - 1, y - 1, w + 2, h + 2, selected ? MenuStyle.OR : MenuStyle.ACCENT_EDGE);
        }
    }

    /** {@link #header}'s bar alone. */
    private static void headerBar(GuiGraphicsExtractor g, int panelX, int panelY, int panelW) {
        GuiRects r = GuiRects.begin(g);
        MenuStyle.dropShadow(r, panelX + 4, panelY + 4, panelW - 8, HEADER_H, 2);
        MenuStyle.bevel(r, panelX + 4, panelY + 4, panelW - 8, HEADER_H, MenuStyle.HEADER_TOP, MenuStyle.HEADER_BOTTOM);
        r.submit();
    }

    /** A screen title: the brand gradient, or bold cheat red for a cheat-only screen. */
    public static void title(GuiGraphicsExtractor g, String s, int x, int y, boolean cheat) {
        if (cheat) {
            g.text(MenuStyle.font(), net.minecraft.network.chat.Component.literal(s)
                    .withStyle(net.minecraft.ChatFormatting.BOLD), x, y, MenuStyle.RED_TITLE, MenuStyle.TEXT_SHADOW);
            return;
        }
        MenuStyle.gradientText(g, s, x, y, 1f, MenuStyle.BRAND_TOP, MenuStyle.BRAND_BOTTOM);
    }


    /** A bold section label in the accent (or cheat red) with a separator running on to {@code x1}. */
    public static void section(GuiGraphicsExtractor g, String label, int x, int y, int x1, boolean red) {
        net.minecraft.network.chat.Component c = net.minecraft.network.chat.Component.literal(label)
                .withStyle(net.minecraft.ChatFormatting.BOLD);
        g.text(MenuStyle.font(), c, x, y, red ? MenuStyle.RED_TITLE : MenuStyle.OR, MenuStyle.TEXT_SHADOW);
        int tw = MenuStyle.font().width(c);
        if (x + tw + 6 < x1) {
            GuiRects r = GuiRects.begin(g);
            MenuStyle.separator(r, x + tw + 6, x1, y + 4);
            r.submit();
        }
    }

    /** {@link #tooltip} beside the mouse at (mx, my), flipped left / up where it would leave a {@code sw x sh} screen. */
    public static void tooltipNear(GuiGraphicsExtractor g, String text, int mx, int my, int sw, int sh) {
        tooltipNear(g, text, mx, my, sw, sh, 0, MenuStyle.ACCENT_EDGE);
    }

    /** {@code text}'s hover box beside the mouse, kept on a {@code sw} x {@code sh} screen. */
    static void tooltipNear(GuiGraphicsExtractor g, String text, int mx, int my, int sw, int sh, int rise, int outline) {
        HoverText.Box box = HoverText.wrap(text, sw, sh);
        int x = mx + 12 + box.w() + 8 > sw ? Math.max(6, mx - box.w() - 16) : mx + 12;
        int y = my + 12 + box.h() + 8 > sh ? Math.max(6, my - box.h() - 16) : my + 12;
        tooltip(g, box, x, y + rise, outline);
    }

    private static int[] lastTooltip;

    /** The last hover box drawn, {x, y, width, height, dividers} with its frame. For the testkit. */
    public static int[] lastTooltip() {
        return lastTooltip == null ? null : lastTooltip.clone();
    }

    public static void tooltip(GuiGraphicsExtractor g, HoverText.Box box, int x, int y) {
        tooltip(g, box, x, y, MenuStyle.ACCENT_EDGE);
    }

    /** A hover description box in the menu's tooltip look, its text's top left at (x, y). */
    private static void tooltip(GuiGraphicsExtractor g, HoverText.Box box, int x, int y, int outline) {
        int w = box.w();
        int h = box.h();
        GuiRects r = GuiRects.begin(g);
        MenuStyle.dropShadow(r, x - 4, y - 4, w + 8, h + 8, 3);
        MenuStyle.bevel(r, x - 4, y - 4, w + 8, h + 8, MenuStyle.TOOLTIP_TOP, MenuStyle.TOOLTIP_BOTTOM);
        r.outline(x - 5, y - 5, w + 10, h + 10, outline);
        int ly = y;
        for (FormattedCharSequence line : box.lines()) {
            if (line == null) {
                r.fill(x, ly + 3, x + w, ly + 4, MenuStyle.alpha(MenuStyle.OR, 0x90));
            }
            ly += line == null ? HoverText.DIVIDER : HoverText.LINE;
        }
        r.submit();
        ly = y;
        for (FormattedCharSequence line : box.lines()) {
            if (line != null) {
                text(g, line, x, ly, MenuStyle.TXT);
            }
            ly += line == null ? HoverText.DIVIDER : HoverText.LINE;
        }
        if (lastTooltip == null) {
            lastTooltip = new int[5];
        }
        lastTooltip[0] = x - 5;
        lastTooltip[1] = y - 5;
        lastTooltip[2] = w + 10;
        lastTooltip[3] = h + 10;
        lastTooltip[4] = box.dividers();
    }
}
