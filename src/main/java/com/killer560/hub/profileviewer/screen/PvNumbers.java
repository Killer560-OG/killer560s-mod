package com.killer560.hub.profileviewer.screen;

import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** The SkyBlockPV pages' numbers, apart from {@link SbpvPages}: its item icons cannot be made before a world is joined. */
final class PvNumbers {

    private PvNumbers() {
    }

    /** The number helpers' formats and compact texts, one set per thread (a format is not thread-safe). The pages write the same
     *  dozens of numbers every frame, and a compact one takes 26 us and 70 KB with a new format, 5 us and 14 KB with a kept one. */
    private static final class Numbers {
        static final ThreadLocal<Numbers> KEPT = ThreadLocal.withInitial(Numbers::new);
        final NumberFormat grouped = NumberFormat.getNumberInstance(Locale.US);
        final NumberFormat hundredths = new DecimalFormat("#.##", DecimalFormatSymbols.getInstance(Locale.US));
        final NumberFormat compact = NumberFormat.getCompactNumberInstance(Locale.US, NumberFormat.Style.SHORT);
        final Map<Compact, String> texts = new HashMap<>();
    }

    private record Compact(double v, int digits, RoundingMode rounding) {
    }

    /** SkyBlockPV's number helpers: toFormattedString (grouping), round() ({@code #.##}) and shorten(n) (compact, US). */
    static String fmt(double v) {
        return Numbers.KEPT.get().grouped.format(v);
    }

    static String round(double v) {
        return Numbers.KEPT.get().hundredths.format(v);
    }

    static String shorten(double v, int digits) {
        return compact(v, digits, RoundingMode.HALF_EVEN);
    }

    /** FishingScreen's stack counts: compact, no fraction, rounded down. */
    static String compactFloor(long v) {
        return compact(v, 0, RoundingMode.FLOOR);
    }

    private static String compact(double v, int digits, RoundingMode rounding) {
        Numbers n = Numbers.KEPT.get();
        if (n.texts.size() > 500) {
            n.texts.clear();
        }
        return n.texts.computeIfAbsent(new Compact(v, digits, rounding), k -> {
            n.compact.setMaximumFractionDigits(digits);
            n.compact.setRoundingMode(rounding);
            return n.compact.format(v);
        });
    }
}
