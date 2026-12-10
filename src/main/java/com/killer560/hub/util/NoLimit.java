package com.killer560.hub.util;

/** The "no limit" value of a limit slider: its right end, shown as the infinity sign. A saved 0 (the old way) loads as no limit. */
public final class NoLimit {
    public static final int NONE = Integer.MAX_VALUE;
    public static final String SYMBOL = "∞";

    private NoLimit() {
    }

    /** Whole {@code v} for a 1..{@code cap} limit: 0 or less (the old no-limit 0 included) is no limit, the rest is clamped to the cap. */
    public static int of(int v, int cap) {
        return v < 1 || v == NONE ? NONE : Math.min(v, cap);
    }

    /** {@code v} for a message or HUD: the number, or the infinity sign. */
    public static String text(int v) {
        return v == NONE ? SYMBOL : String.valueOf(v);
    }
}
