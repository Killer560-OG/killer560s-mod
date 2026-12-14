package com.killer560.hub.util;

/**
 * The one pulse every highlight and search match in the mod shares (the RNG Meter best item's): a 1 s sine, the fill
 * swinging from a quarter to 85% and the border from its color to white. Nothing allocated.
 */
public final class HighlightPulse {

    private static final long PERIOD_MS = 1000;
    /** Test hook: when 0 or more, the pulse reads this time instead of the wall clock. */
    public static volatile long clockForTest = -1L;

    private HighlightPulse() {
    }

    /** Strength 0..1 at {@code ms}. */
    public static double level(long ms) {
        return 0.5 + 0.5 * Math.sin(2 * Math.PI * (ms % PERIOD_MS) / PERIOD_MS);
    }

    public static double level() {
        return level(clockForTest >= 0 ? clockForTest : System.currentTimeMillis());
    }

    /** A fill behind the item, in {@code argb}'s color; an alpha of 0 (turned off) stays off. */
    public static int fill(int argb) {
        return alpha(argb, 0.25 + 0.6 * level());
    }

    /** A wash on top of the item, which has to stay readable: the same curve, weaker. */
    public static int over(int argb) {
        return alpha(argb, 0.1 + 0.4 * level());
    }

    /** A border: opaque, from its color toward white. */
    public static int edge(int argb) {
        return argb >>> 24 == 0 ? argb : 0xFF000000 | towardWhite(argb, level());
    }

    public static int towardWhite(int rgb, double f) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        return (int) (r + (255 - r) * f) << 16 | (int) (g + (255 - g) * f) << 8 | (int) (b + (255 - b) * f);
    }

    private static int alpha(int argb, double a) {
        return argb >>> 24 == 0 ? argb : (int) (255 * a) << 24 | (argb & 0xFFFFFF);
    }
}
