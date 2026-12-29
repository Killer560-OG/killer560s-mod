package com.killer560.hub.gui.profit;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;
import java.util.Locale;

/** The pieces a profit screen is built from: headline cards and a net-per-run graph. Nothing here knows what a dungeon
 *  is; everything arrives as plain numbers and strings, so any tracker can draw the same screen. */
public final class ProfitPanels {

    public static final int ACCENT = 0xFFCC6600;
    public static final int DIM = 0xFF7A7A7A;
    public static final int TEXT = 0xFFE8E8E8;
    public static final int GOOD = 0xFF4ADE80;
    public static final int BAD = 0xFFEF4444;

    private ProfitPanels() {
    }

    /**
     * One headline figure: what it is, the figure, and what it is made of. Colors given as {@link #GOOD} / {@link #BAD} /
     * {@link #TEXT} / {@link #ACCENT} / {@link #DIM} are mapped to the theme's own.
     */
    public record Card(String label, String value, int valueColor, String sub, int stripe) {
    }

    private static final int CARD_GAP = 6;

    /** How many of {@code n} cards stand side by side: four take two flatter rows on a narrow window. */
    private static int perRow(int n, int w) {
        return n == 4 && w < 482 ? 2 : n;
    }

    private static int cardW(int n, int w) {
        int side = perRow(n, w);
        return (w - CARD_GAP * (side - 1)) / side;
    }

    private static int cardH(List<Card> cards, int w) {
        int h = perRow(cards.size(), w) < cards.size() ? 34 : 46;
        for (Card c : cards) {
            if (MenuStyle.font().width(c.sub()) > cardW(cards.size(), w) - 14) {
                return h + 10;
            }
        }
        return h;
    }

    /** The height {@link #cards} takes on a window {@code w} wide inside. */
    public static int cardsHeight(List<Card> cards, int w) {
        int rows = cards.size() / perRow(cards.size(), w);
        return rows * (cardH(cards, w) + CARD_GAP) - CARD_GAP;
    }

    /** The headline figures over the whole width: raised cards with their stripe on the left. */
    public static void cards(GuiGraphicsExtractor g, List<Card> cards, int x, int y, int w) {
        int side = perRow(cards.size(), w);
        int cardW = cardW(cards.size(), w);
        int cardH = cardH(cards, w);
        for (int i = 0; i < cards.size(); i++) {
            card(g, cards.get(i), x + i % side * (cardW + CARD_GAP), y + i / side * (cardH + CARD_GAP), cardW, cardH,
                    side < cards.size());
        }
    }

    /** {@code flat}: the figure beside its name, not under it. */
    private static void card(GuiGraphicsExtractor g, Card c, int x, int y, int w, int h, boolean flat) {
        ScreenChrome.card(g, x, y, w, h, false);
        ScreenChrome.stripe(g, x, y, h, themed(c.stripe()));
        Font font = MenuStyle.font();
        int room = w - 14;
        int valueW = font.width(c.value());
        MenuStyle.text(g, MenuStyle.ellipsize(c.label().toUpperCase(Locale.ROOT), flat ? room - valueW - 6 : room), x + 10,
                y + 8, MenuStyle.DIM);
        MenuStyle.text(g, c.value(), flat ? x + w - 6 - valueW : x + 10, flat ? y + 8 : y + 22, themed(c.valueColor()));
        int subY = flat ? y + 20 : y + 32;
        if (font.width(c.sub()) <= room) {
            MenuStyle.text(g, c.sub(), x + 10, subY, MenuStyle.DIM2);
            return;
        }
        for (String line : MenuStyle.wrap(c.sub(), room, 2)) {
            MenuStyle.text(g, line, x + 10, subY, MenuStyle.DIM2);
            subY += 10;
        }
    }

    /** One of this class's fixed colors as the active theme draws it (anything else made readable on the panel). */
    public static int themed(int c) {
        if (c == GOOD) {
            return ScreenChrome.good();
        }
        if (c == BAD) {
            return ScreenChrome.bad();
        }
        if (c == TEXT) {
            return MenuStyle.TXT;
        }
        if (c == ACCENT) {
            return MenuStyle.OR;
        }
        return c == DIM ? MenuStyle.DIM : ScreenChrome.readable(c);
    }

    /**
     * Net-per-run bars, newest on the right, with a zero line, in the menu's active theme in a recessed well. Drawn
     * straight, not averaged: profit is long flat runs with occasional spikes, and smoothing hides them. Bars narrower than
     * a pixel are merged by the largest magnitude in the bucket, so a spike is never averaged away. Nothing where the
     * window leaves no room for bars.
     *
     * @param values net profit per run, oldest first; may be empty
     */
    public static void themedBarGraph(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, long[] values) {
        if (h < 24) {
            return;
        }
        ScreenChrome.well(g, x, y, w, h);
        bars(g, font, x, y, w, h, values, MenuStyle.OR, ScreenChrome.bad(), MenuStyle.DIM, MenuStyle.TRACK,
                MenuStyle.TEXT_SHADOW);
    }

    private static void bars(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, long[] values, int up,
            int down, int dim, int zero, boolean shadow) {
        if (values.length == 0) {
            String none = "No runs logged yet";
            g.text(font, none, x + (w - font.width(none)) / 2, y + h / 2 - 4, dim, shadow);
            return;
        }
        long max = 0;
        long min = 0;
        for (long v : values) {
            max = Math.max(max, v);
            min = Math.min(min, v);
        }
        if (max == 0 && min == 0) {
            max = 1;
        }
        int plotX = x + 4;
        int plotW = w - 8;
        int plotY = y + 4;
        int plotH = h - 16;
        long span = Math.max(1L, max - min);
        int zeroY = plotY + (int) ((double) max / span * plotH);

        g.fill(plotX, zeroY, plotX + plotW, zeroY + 1, zero);

        int buckets = Math.min(plotW, values.length);
        for (int b = 0; b < buckets; b++) {
            int from = (int) ((long) b * values.length / buckets);
            int to = (int) ((long) (b + 1) * values.length / buckets);
            long peak = 0;
            for (int i = from; i < Math.max(to, from + 1) && i < values.length; i++) {
                if (Math.abs(values[i]) > Math.abs(peak)) {
                    peak = values[i];
                }
            }
            int barX = plotX + (int) ((long) b * plotW / buckets);
            int barW = Math.max(1, plotW / buckets);
            int px = (int) ((double) Math.abs(peak) / span * plotH);
            if (px < 1 && peak != 0) {
                px = 1;
            }
            if (peak >= 0) {
                g.fill(barX, zeroY - px, barX + barW, zeroY, up);
            } else {
                g.fill(barX, zeroY, barX + barW, zeroY + px, down);
            }
        }
        g.text(font, coins(max), plotX, plotY - 1, dim, shadow);
        String lo = coins(min);
        g.text(font, lo, plotX, y + h - 10, dim, shadow);
        String count = values.length + " runs";
        g.text(font, count, x + w - 4 - font.width(count), y + h - 10, dim, shadow);
    }

    /** Short coin formatting - 1.23B / 45.6M / 789K. The screens deal in billions and a raw figure is unreadable. */
    public static String coins(long v) {
        long a = Math.abs(v);
        String sign = v < 0 ? "-" : "";
        if (a >= 1_000_000_000L) {
            return String.format(Locale.US, "%s%.2fB", sign, a / 1_000_000_000.0);
        }
        if (a >= 1_000_000L) {
            return String.format(Locale.US, "%s%.2fM", sign, a / 1_000_000.0);
        }
        return a >= 1_000L ? String.format(Locale.US, "%s%.1fK", sign, a / 1_000.0) : sign + a;
    }

    /** Same, but always carrying an explicit + so a profit reads as one at a glance. */
    public static String signedCoins(long v) {
        return (v >= 0 ? "+" : "") + coins(v);
    }
}
