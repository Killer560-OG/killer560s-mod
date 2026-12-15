package com.killer560.hub.util;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Coins as a player types them: digits with optional commas, or a number with a k / m / b suffix ("2.5m"). */
public final class CoinText {

    private static final Pattern COINS = Pattern.compile("^(\\d{1,15}(?:\\.\\d{1,6})?)([kmb]?)$");

    private CoinText() {
    }

    /** Empty is 0; above {@code max} is clamped; a fraction of a coin is dropped; null when the text is not of that shape. */
    public static Long parse(String text, long max) {
        if (text == null) {
            return null;
        }
        String t = text.replace(",", "").replace(" ", "").replace("_", "").toLowerCase(Locale.ROOT);
        if (t.isEmpty()) {
            return 0L;
        }
        Matcher m = COINS.matcher(t);
        if (!m.matches()) {
            return null;
        }
        BigDecimal v = new BigDecimal(m.group(1));
        switch (m.group(2)) {
            case "k" -> v = v.movePointRight(3);
            case "m" -> v = v.movePointRight(6);
            case "b" -> v = v.movePointRight(9);
            default -> {
            }
        }
        return v.compareTo(BigDecimal.valueOf(max)) > 0 ? max : v.longValue();
    }
}
