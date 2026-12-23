package com.killer560.hub.util;

/** Roman numerals, as item names print levels and tiers. */
public final class Roman {

    private Roman() {
    }

    /** Whether {@code s} is a non-empty Roman numeral made only of I V X L C D M. */
    public static boolean is(String s) { return s != null && !s.isEmpty() && s.length() <= 15 && s.matches("[IVXLCDM]+"); }

    /** Value of a Roman numeral (subtractive notation); 0 if {@code s} is not one. */
    public static int value(String s) {
        if (!is(s)) return 0;
        int total = 0;
        int prev = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            int v = switch (s.charAt(i)) {
                case 'I' -> 1;
                case 'V' -> 5;
                case 'X' -> 10;
                case 'L' -> 50;
                case 'C' -> 100;
                case 'D' -> 500;
                default -> 1000;
            };
            total += v < prev ? -v : v;
            prev = Math.max(prev, v);
        }
        return total;
    }
}
