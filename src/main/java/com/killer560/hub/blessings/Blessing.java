package com.killer560.hub.blessings;

import java.util.regex.Pattern;

/**
 * The five dungeon blessings, their tab-footer patterns and their display colors. One generic Roman-numeral group
 * matches every blessing, so a raised level cap still parses. Levels only, never a derived stat.
 */
public enum Blessing {

    POWER("Power", 0xFFAA0000),
    TIME("Time", 0xFFFFAA00),
    WISDOM("Wisdom", 0xFF55FFFF),
    STONE("Stone", 0xFFAAAAAA),
    LIFE("Life", 0xFF00AA00);

    private final String displayName;
    private final int defaultColor;
    private final Pattern pattern;

    Blessing(String displayName, int defaultColor) {
        this.displayName = displayName;
        this.defaultColor = defaultColor;
        this.pattern = Pattern.compile("Blessing of " + displayName + " ([IVXLC]{1,8})");
    }

    public String displayName() {
        return displayName;
    }

    public int defaultColor() {
        return defaultColor;
    }

    Pattern pattern() {
        return pattern;
    }

    /** Roman numeral -> int; 0 for anything malformed, so a garbled footer line can never lower a level. */
    public static int parseRoman(String roman) {
        if (roman == null || roman.isEmpty()) {
            return 0;
        }
        int total = 0;
        int prev = 0;
        for (int i = roman.length() - 1; i >= 0; i--) {
            int value = switch (roman.charAt(i)) {
                case 'I' -> 1;
                case 'V' -> 5;
                case 'X' -> 10;
                case 'L' -> 50;
                case 'C' -> 100;
                default -> 0;
            };
            if (value == 0) {
                return 0;
            }
            total += value < prev ? -value : value;
            prev = Math.max(prev, value);
        }
        return total;
    }

    /** 1 -> "I"... for the "Roman Numerals" HUD style; the plain number above 3999 or at 0. */
    public static String toRoman(int value) {
        if (value <= 0 || value > 3999) {
            return String.valueOf(value);
        }
        int[] values = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] symbols = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder sb = new StringBuilder();
        int left = value;
        for (int i = 0; i < values.length; i++) {
            while (left >= values[i]) {
                left -= values[i];
                sb.append(symbols[i]);
            }
        }
        return sb.toString();
    }
}
