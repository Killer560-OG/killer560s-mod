package com.killer560.hub.qol;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * A small arithmetic parser for the Calculator: + - * / (and x for times), ^, brackets, decimals, thousands commas and
 * the k / m / b / t suffixes Skyblock prices use ("1.5m", "2k*3", "(64+32)*1,250"). Bounded: at most 64 characters and
 * 20 levels of brackets, so a pasted wall of text cannot recurse deep. {@link #eval} returns NaN for anything it cannot
 * read, never throws.
 */
public final class CalcParser {

    public static final int MAX_LENGTH = 64;
    private static final int MAX_DEPTH = 20;

    private final String s;
    private int pos;
    private int depth;

    private CalcParser(String s) {
        this.s = s;
    }

    /** The value of {@code text}, or NaN when it is not an expression. */
    public static double eval(String text) {
        if (text == null) {
            return Double.NaN;
        }
        String t = text.trim().toLowerCase(Locale.ROOT).replace(",", "").replace(" ", "");
        if (t.isEmpty() || t.length() > MAX_LENGTH) {
            return Double.NaN;
        }
        try {
            CalcParser p = new CalcParser(t);
            double v = p.expr();
            if (p.pos != t.length() || Double.isInfinite(v)) {
                return Double.NaN;
            }
            return v;
        } catch (RuntimeException e) {
            return Double.NaN;
        }
    }

    /** True when {@code text} is worth a preview: it parses and is more than a plain number. */
    public static boolean isExpression(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String t = text.trim().toLowerCase(Locale.ROOT).replace(",", "");
        boolean plain = t.matches("\\d{1,15}(?:\\.\\d{1,6})?");
        return !plain && !Double.isNaN(eval(text));
    }

    /** "1234567.5" -> "1,234,567.5"; up to 2 decimals, none for a whole number. */
    public static String format(double v) {
        if (Double.isNaN(v)) {
            return "?";
        }
        BigDecimal b = BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros();
        if (b.scale() <= 0) {
            return String.format(Locale.US, "%,d", b.longValue());
        }
        String whole = String.format(Locale.US, "%,d", b.longValue());
        String frac = b.toPlainString();
        frac = frac.substring(frac.indexOf('.'));
        return (v < 0 && b.longValue() == 0 ? "-" : "") + whole + frac;
    }

    private double expr() {
        double v = term();
        while (pos < s.length()) {
            char c = s.charAt(pos);
            if (c == '+') {
                pos++;
                v += term();
            } else if (c == '-') {
                pos++;
                v -= term();
            } else {
                break;
            }
        }
        return v;
    }

    private double term() {
        double v = power();
        while (pos < s.length()) {
            char c = s.charAt(pos);
            if (c == '*' || c == 'x') {
                pos++;
                v *= power();
            } else if (c == '/') {
                pos++;
                double d = power();
                if (d == 0) {
                    throw new ArithmeticException("divide by zero");
                }
                v /= d;
            } else {
                break;
            }
        }
        return v;
    }

    private double power() {
        double base = unary();
        if (pos < s.length() && s.charAt(pos) == '^') {
            pos++;
            return Math.pow(base, power());
        }
        return base;
    }

    private double unary() {
        if (pos < s.length() && s.charAt(pos) == '-') {
            pos++;
            return -unary();
        }
        if (pos < s.length() && s.charAt(pos) == '+') {
            pos++;
            return unary();
        }
        return primary();
    }

    private double primary() {
        if (pos >= s.length()) {
            throw new IllegalArgumentException("end");
        }
        if (s.charAt(pos) == '(') {
            if (++depth > MAX_DEPTH) {
                throw new IllegalArgumentException("too deep");
            }
            pos++;
            double v = expr();
            if (pos >= s.length() || s.charAt(pos) != ')') {
                throw new IllegalArgumentException("no )");
            }
            pos++;
            depth--;
            return suffix(v);
        }
        int start = pos;
        while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) {
            pos++;
        }
        if (start == pos) {
            throw new IllegalArgumentException("no number at " + pos);
        }
        return suffix(Double.parseDouble(s.substring(start, pos)));
    }

    private double suffix(double v) {
        if (pos < s.length()) {
            switch (s.charAt(pos)) {
                case 'k' -> {
                    pos++;
                    return v * 1e3;
                }
                case 'm' -> {
                    pos++;
                    return v * 1e6;
                }
                case 'b' -> {
                    pos++;
                    return v * 1e9;
                }
                case 't' -> {
                    pos++;
                    return v * 1e12;
                }
                default -> {
                    return v;
                }
            }
        }
        return v;
    }
}
