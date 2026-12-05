package com.killer560.hub.playerstats;

import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.playerstats.PlayerStatsConfig.BarStyle;
import com.killer560.hub.playerstats.StatElements.Readout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Draws the Health and Mana Bars in the Sleek and Bold styles and keeps their animation. Everything is colored quads in
 * one reused {@link GuiRects} (no texture), inside the element's box: icon at the left, a Beside number at the right,
 * the track in between. Number strings are built only when a value changes ({@link StatElements}).
 */
public final class BarPainter {

    private BarPainter() {
    }

    private static final int N = Readout.values().length;

    private static final float[] shown = new float[N];
    private static final float[] shownOver = new float[N];
    private static final float[] ghost = new float[N];
    private static final long[] ghostHoldUntil = new long[N];
    private static final long[] lastNanos = new long[N];

    /** How long the ghost holds after a hit before it drains, and how fast (share of the bar per s). */
    static final long GHOST_HOLD_NANOS = 400_000_000L;
    static final float GHOST_DRAIN_PER_SECOND = 0.9f;
    /** Easing rate: the gap to the target shrinks by e every 1/RATE seconds (about 99% in a third of a second). */
    static final float EASE_RATE = 14f;
    /** Not drawn for this long: the next draw starts at the value instead of easing from a stale one. */
    private static final long STALE_NANOS = 1_000_000_000L;

    /** Length of the track (the part of the box that fills). */
    public static final int[] lastTrack = new int[N];
    /** Filled length of the main value. */
    public static final int[] lastFill = new int[N];
    /** Length of the overflow layer (absorption on health, overflow mana on mana); 0 when none is drawn. */
    public static final int[] lastOverflow = new int[N];
    /** Length of the damage ghost past the fill; 0 when none is drawn. */
    public static final int[] lastGhost = new int[N];
    /** System.nanoTime of the last draw. */
    public static final long[] lastDrawNanos = new long[N];
    /** Units from each edge of the element's box to the fill area (icon, frame and Beside number on their sides). */
    public static final int[] lastInsetLeft = new int[N];
    /** Size in units of the icon the last draw put at the bar's left; 0 for none. */
    public static final int[] lastIcon = new int[N];
    public static final int[] lastInsetTop = new int[N];
    public static final int[] lastInsetRight = new int[N];
    public static final int[] lastInsetBottom = new int[N];
    /** The element's box as drawn, in GUI units through the current pose: {x0, y0, x1, y1} per readout, 4 apart. */
    public static final float[] lastScreenBox = new float[N * 4];

    private static final GuiRects RECTS = GuiRects.reusable();

    // Icons: real items, made once.
    private static ItemStack[] icons;

    /** Fill fraction 0..1, overflow fraction 0..1, from the last {@link #animate} call (render thread scratch). */
    private static float outFill;
    private static float outOver;
    private static float outGhost;

    /** Advances bar {@code r}'s animation to {@code target}/{@code over} (0..1) and leaves the fractions in {@link #outFill}, {@link #outOver}, {@link #outGhost}. {@code snap} draws the value as is. */
    static void animate(Readout r, float target, float over, boolean smooth, boolean ghostOn, boolean snap, long now) {
        int i = r.ordinal();
        long last = lastNanos[i];
        lastNanos[i] = now;
        boolean stale = last == 0L || now - last > STALE_NANOS || now < last;
        float dt = stale ? 0f : (now - last) / 1_000_000_000f;
        float prev = shown[i];
        if (stale || snap || !smooth) {
            shown[i] = target;
            shownOver[i] = over;
        } else {
            float k = 1f - (float) Math.exp(-EASE_RATE * dt);
            shown[i] = ease(prev, target, k);
            shownOver[i] = ease(shownOver[i], over, k);
        }
        if (!ghostOn || stale || snap) {
            ghost[i] = shown[i];
            ghostHoldUntil[i] = 0L;
        } else {
            if (target < prev - 0.002f) {
                // A hit: the ghost marks where the bar was and holds there a moment.
                ghost[i] = Math.max(ghost[i], prev);
                ghostHoldUntil[i] = now + GHOST_HOLD_NANOS;
            }
            if (now >= ghostHoldUntil[i]) {
                ghost[i] -= GHOST_DRAIN_PER_SECOND * dt;
            }
            if (ghost[i] < shown[i]) {
                ghost[i] = shown[i];
            }
        }
        outFill = shown[i];
        outOver = shownOver[i];
        outGhost = ghost[i];
    }

    private static float ease(float from, float to, float k) {
        float v = from + (to - from) * k;
        return Math.abs(to - v) < 0.0005f ? to : v;
    }

    /** Draws bar {@code r} in {@code style} in the box {@code (x, y, w, h)}; {@code fill}/{@code over} are 0..1 fractions, {@code value} the number (or null), {@code besideReserve} the room for it when Beside (0 = Inside). */
    static void draw(GuiGraphicsExtractor g, PlayerStatsConfig cfg, Readout r, BarStyle style, int x, int y, int w,
                     int h, float fill, float over, int overColor, String value, int besideReserve, float textScale,
                     boolean preview, long now) {
        animate(r, fill, over, cfg.isBarSmooth(), cfg.isBarDamageGhost(), preview, now);
        int i = r.ordinal();
        lastDrawNanos[i] = now;

        int iconRoom = iconRoom(cfg, w, h);
        boolean icon = iconRoom > 0;
        int tx0 = x + iconRoom;
        int tx1 = x + w - besideReserve;
        if (tx1 - tx0 < 12) {
            // Never reached through StatElements, which keeps a 24-unit track before it puts a number beside.
            besideReserve = 0;
            value = null;
            tx1 = x + w;
        }
        int tw = tx1 - tx0;
        boolean bold = style == BarStyle.BOLD;
        int frame = bold ? (h >= 8 ? 2 : h >= 5 ? 1 : 0) : (h >= 5 ? 1 : 0);
        boolean round = cfg.isBarRounded() && frame > 0 && tw >= 6;
        int ix0 = tx0 + frame;
        int ix1 = tx1 - frame;
        int iy0 = y + frame;
        int iy1 = y + h - frame;
        int iw = Math.max(0, ix1 - ix0);
        int ih = Math.max(0, iy1 - iy0);
        int color = cfg.getReadoutColor(r);

        int filled = Math.round(iw * clamp01(outFill));
        int ghostEnd = Math.round(iw * clamp01(outGhost));
        int seg = 0;
        int segX = 0;
        if (outOver > 0f) {
            seg = Math.max(1, Math.min(iw, Math.round(iw * clamp01(outOver))));
            segX = Math.min(filled, iw - seg);
        }
        lastTrack[i] = iw;
        lastFill[i] = filled;
        lastOverflow[i] = seg;
        lastGhost[i] = Math.max(0, ghostEnd - filled);
        lastInsetLeft[i] = ix0 - x;
        lastIcon[i] = icon ? iconRoom - ICON_GAP : 0;
        lastInsetTop[i] = iy0 - y;
        lastInsetRight[i] = x + w - ix1;
        lastInsetBottom[i] = y + h - iy1;
        var pm = g.pose();
        lastScreenBox[i * 4] = pm.m00() * x + pm.m20();
        lastScreenBox[i * 4 + 1] = pm.m11() * y + pm.m21();
        lastScreenBox[i * 4 + 2] = pm.m00() * (x + w) + pm.m20();
        lastScreenBox[i * 4 + 3] = pm.m11() * (y + h) + pm.m21();

        GuiRects q = RECTS.start(g);
        // Rounded corners: the outer ring skips two units at each corner; the track's corner unit is repainted in the frame color.
        int outer = bold ? 0xFF000000 : 0xF0141010;
        // The mod's orange, darkened so the fill stays the brightest thing on the bar.
        int rim = 0xFFB85C0A;
        if (frame > 0) {
            ring(q, tx0, y, tx1, y + h, outer, round ? 2 : 0);
            if (frame == 2) {
                ring(q, tx0 + 1, y + 1, tx1 - 1, y + h - 1, rim, round ? 1 : 0);
            }
        }
        if (iw > 0 && ih > 0) {
            q.fill(ix0, iy0, ix1, iy1, cfg.getBarBackground());
            // ghost: where the bar was before the hit
            if (ghostEnd > filled) {
                q.fill(ix0 + filled, iy0, ix0 + ghostEnd, iy1, ghostColor(color));
            }
            if (filled > 0) {
                shade(q, ix0, iy0, ix0 + filled, iy1, color, bold);
            }
            if (seg > 0) {
                shade(q, ix0 + segX, iy0, ix0 + segX + seg, iy1, overColor, bold);
            }
            boolean deep = ih >= 4;
            int lit = Math.max(filled, seg > 0 ? segX + seg : 0);
            if (deep && lit > 0) {
                q.fill(ix0, iy0 + 1, ix0 + lit, iy0 + 2, bold ? 0x80FFFFFF : 0x60FFFFFF);
            }
            // inner shadow
            if (deep) {
                q.fill(ix0, iy0, ix1, iy0 + 1, 0x70000000);
                q.fill(ix0, iy0 + 1, ix0 + 1, iy1, 0x40000000);
                q.fill(ix0 + 1, iy1 - 1, ix1, iy1, 0x30000000);
            }
            // Bold: quarter notches
            if (bold && iw >= 24) {
                for (int k = 1; k < 4; k++) {
                    int nx = ix0 + iw * k / 4;
                    q.fill(nx, iy0 + 1, nx + 1, iy1, 0x48000000);
                }
            }
        }
        if (round && iw >= 2 && ih >= 2) {
            int cap = frame == 2 ? rim : outer;
            q.fill(ix0, iy0, ix0 + 1, iy0 + 1, cap);
            q.fill(ix1 - 1, iy0, ix1, iy0 + 1, cap);
            q.fill(ix0, iy1 - 1, ix0 + 1, iy1, cap);
            q.fill(ix1 - 1, iy1 - 1, ix1, iy1, cap);
        }
        q.submit();

        if (icon) {
            int size = iconRoom - ICON_GAP;
            drawIcon(g, r, x, y + (h - size) / 2, size, color);
        }
        if (value != null) {
            Font font = Minecraft.getInstance().font;
            if (besideReserve > 0) {
                StatElements.drawAt(g, font, value, tx1 + StatElements.BESIDE_GAP, y, h, textScale, color | 0xFF000000);
            } else {
                StatElements.drawCentred(g, font, value, tx0, y, tw, h, textScale, 0xFFFFFFFF);
            }
        }
    }

    /** Units between the icon and the track. */
    static final int ICON_GAP = 2;
    /** The small icon: 8 units, a native 16-pixel item at GUI scale 2. */
    static final int SMALL_ICON = 8;
    /** Track a bar keeps beside its icon. */
    private static final int MIN_TRACK = 24;

    /** Units the icon takes at the box's left (square plus {@link #ICON_GAP}), 0 when off or no room; short bars get the {@link #SMALL_ICON} while {@link #MIN_TRACK} remains, under 6 thick none. */
    static int iconRoom(PlayerStatsConfig cfg, int w, int h) {
        if (!cfg.isBarIcons() || h < 6) return 0;
        if (w >= 3 * h + 20) return h + ICON_GAP;
        int small = Math.min(h, SMALL_ICON);
        return w - small - ICON_GAP >= MIN_TRACK ? small + ICON_GAP : 0;
    }

    /** A one-unit ring just inside {@code [x0,x1) x [y0,y1)} with corner {@code radius} 0 (square), 1 or 2 units cut. */
    private static void ring(GuiRects q, int x0, int y0, int x1, int y1, int argb, int radius) {
        int c = Math.max(0, Math.min(2, radius));
        int side = c == 0 ? 1 : c;
        q.fill(x0 + c, y0, x1 - c, y0 + 1, argb);
        q.fill(x0 + c, y1 - 1, x1 - c, y1, argb);
        q.fill(x0, y0 + side, x0 + 1, y1 - side, argb);
        q.fill(x1 - 1, y0 + side, x1, y1 - side, argb);
        if (c == 2) {
            q.fill(x0 + 1, y0 + 1, x0 + 2, y0 + 2, argb);
            q.fill(x1 - 2, y0 + 1, x1 - 1, y0 + 2, argb);
            q.fill(x0 + 1, y1 - 2, x0 + 2, y1 - 1, argb);
            q.fill(x1 - 2, y1 - 2, x1 - 1, y1 - 1, argb);
        }
    }

    /** The fill's shading: Sleek one gradient, lighter at the top; Bold a bright upper band over a deeper lower one. */
    private static void shade(GuiRects q, int x0, int y0, int x1, int y1, int color, boolean bold) {
        int h = y1 - y0;
        if (!bold || h < 4) {
            q.gradient(x0, y0, x1, y1, mix(color, 0xFFFFFFFF, 0.28f), mix(color, 0xFF000000, 0.32f));
            return;
        }
        int mid = y0 + h / 2;
        q.gradient(x0, y0, x1, mid, mix(color, 0xFFFFFFFF, 0.42f), mix(color, 0xFFFFFFFF, 0.08f));
        q.gradient(x0, mid, x1, y1, mix(color, 0xFF000000, 0.12f), mix(color, 0xFF000000, 0.45f));
    }

    private static int ghostColor(int color) { return (mix(color, 0xFFFFFFFF, 0.6f) & 0x00FFFFFF) | 0xC8000000; }

    /** {@code a} moved {@code t} of the way to {@code b}, per channel; alpha is {@code a}'s (at least opaque-ish). */
    static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = Math.round(ar + (br - ar) * t);
        int gg = Math.round(ag + (bg - ag) * t);
        int bl = Math.round(ab + (bb - ab) * t);
        int alpha = (a >>> 24) == 0 ? 0xFF : a >>> 24;
        return alpha << 24 | r << 16 | gg << 8 | bl;
    }

    private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }

    /** The stat's item, drawn into a {@code size}-unit square at {@code (x, y)} (items are 16 units; scaled to fit). */
    private static void drawIcon(GuiGraphicsExtractor g, Readout r, int x, int y, int size, int color) {
        if (r == Readout.VITALITY_BAR) {
            drawGlyph(g, VITALITY_GLYPH, x, y, size, color | 0xFF000000);
            return;
        }
        ItemStack stack = icon(r);
        if (stack == null) return;
        var pose = g.pose();
        pose.pushMatrix();
        try {
            pose.translate(x, y);
            pose.scale(size / 16f, size / 16f);
            g.item(stack, 0, 0);
        } finally {
            pose.popMatrix();
        }
    }

    /** Hypixel's Vitality symbol: the hot-springs sign, drawn from vanilla's Unifont fallback. */
    static final String VITALITY_GLYPH = "♨";
    /** The glyph's ink at text size (about 4x6 units, center 1.2 left of the cell's): sized and centered by ink, not the cell. */
    private static final float GLYPH_ROWS = 6f;
    private static final float GLYPH_NUDGE_X = 1.2f;

    /** Glyph-pixel outline offsets (eight directions). */
    private static final int[] GX = {-1, 0, 1, -1, 1, -1, 0, 1};
    private static final int[] GY = {-1, -1, -1, 0, 0, 1, 1, 1};

    /** {@code glyph} in {@code color}, outlined, filling most of a {@code size}-unit square; the outline is one glyph pixel (half a unit) and the scale keeps a glyph pixel a whole number of screen pixels. */
    private static void drawGlyph(GuiGraphicsExtractor g, String glyph, int x, int y, int size, int color) {
        Font font = Minecraft.getInstance().font;
        var pose = g.pose();
        float p = pose.m00() * Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        float fit = (size - 1) / (float) GLYPH_ROWS;
        // Whole screen pixels per glyph pixel, at least one when the glyph still fits the square.
        int screenPx = (int) Math.floor(fit * 0.5f * p + 1e-3f);
        if (screenPx < 1 && p > 0f && GLYPH_ROWS * 2f / p <= size) {
            screenPx = 1;
        }
        float s = screenPx >= 1 && p > 0f ? 2f * screenPx / p : fit;
        // Whole pixels only while that keeps 80% of the size, else the full fit (small icons would be unreadable).
        if (s < 0.8f * fit) {
            s = fit;
        }
        int ink = Math.max(1, font.width(glyph) - 1);
        pose.pushMatrix();
        try {
            pose.translate(x + (size - ink * s) / 2f + GLYPH_NUDGE_X * s, y + (size - 8f * s) / 2f);
            pose.scale(s, s);
            for (int k = 0; k < GX.length; k++) {
                pose.pushMatrix();
                pose.translate(GX[k] * 0.5f, GY[k] * 0.5f);
                g.text(font, glyph, 0, 0, StatElements.OUTLINE, false);
                pose.popMatrix();
            }
            g.text(font, glyph, 0, 0, color, false);
        } finally {
            pose.popMatrix();
        }
    }

    /** Hypixel's own stat icons where it has one, vanilla's obvious ones for the rest. */
    static ItemStack icon(Readout r) {
        if (icons == null) {
            ItemStack[] a = new ItemStack[N];
            a[Readout.HEALTH_BAR.ordinal()] = new ItemStack(Items.GOLDEN_APPLE);
            a[Readout.MANA_BAR.ordinal()] = new ItemStack(Items.ENCHANTED_BOOK);
            a[Readout.DEFENCE_BAR.ordinal()] = new ItemStack(Items.IRON_CHESTPLATE);
            a[Readout.XP_BAR.ordinal()] = new ItemStack(Items.EXPERIENCE_BOTTLE);
            a[Readout.OTHER_BAR.ordinal()] = new ItemStack(Items.CLOCK);
            a[Readout.DRILL_FUEL_BAR.ordinal()] = new ItemStack(Items.PRISMARINE_SHARD);
            icons = a;
        }
        return icons[r.ordinal()];
    }
}
