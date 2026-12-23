package com.killer560.hub.util;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The mod's one math parser: Calc Command, Sign Preview and the inventory search bar.
 * <ul>
 *   <li>{@code + - * x / ^ **}, brackets and {@code sqrt}. A bracket or {@code sqrt} touching a value multiplies:
 *   {@code 2(3+4)}, {@code (1+1)2}. The minus of {@code -2^2} belongs to the 2, so that is 4.</li>
 *   <li>Behind a number or a bracket, one or more of {@code k m b t}, {@code s} (a stack, 64), {@code e} (an enchanted
 *   item's worth, 160), {@code !} (factorial: {@code 3!!} is {@code (3!)!}) and {@code %}.</li>
 *   <li>{@code N%} is N hundredths: {@code 200*5%} and {@code 5% of 200} are 10. Added or subtracted, it is that share of
 *   everything before it: {@code 2m+5%} is 2.1m. Percentages among themselves stay a percentage: {@code 2m-(1%+2%)} is
 *   1.94m. {@code 5%+2m} and {@code 10%3} can be read two ways and are refused.</li>
 * </ul>
 * Sizes are bounded ({@link #MAX_FACTORIAL}, {@link #MAX_DIGITS}), so nothing typed can hold up a frame.
 */
public final class CalcParser {

    /** Where the text was typed: each place keeps its own reading of commas, spaces and {@code 2^3^2}. */
    public enum Style {
        /** /calc and signs: a comma groups thousands, spaces mean nothing, {@code 2^3^2} is {@code 2^9}. */
        CHAT(64, 2),
        /** The search bar: a comma is a decimal point, {@code 2^3^2} is {@code 8^2}, every step rounds to 5 places, and
         *  "2 3" and "+5%" are words to look for. */
        SEARCH(200, 5);

        private final int maxLength;
        private final int decimals;

        Style(int maxLength, int decimals) {
            this.maxLength = maxLength;
            this.decimals = decimals;
        }
    }

    /**
     * @param answer the value as shown ("1,234.5"), null when the text cannot be worked out
     * @param sum    whether there is anything to work out: false for a number on its own
     * @param why    what is wrong with the text, null when it has an answer
     */
    public record Result(String answer, boolean sum, String why) {

        /** The answer of a text that is more than a number, else null. */
        public String sumAnswer() {
            return sum ? answer : null;
        }
    }

    private static final int MAX_FACTORIAL = 1000;
    private static final int MAX_DIGITS = 10_000;
    private static final BigDecimal MAX_WHOLE_POWER = BigDecimal.valueOf(999_999_999); // BigDecimal.pow takes no more
    /** The longest answer the search bar has room for. A longer one reads "1.551121 x 10^25", which can be typed back in. */
    private static final int MAX_SHOWN_DIGITS = 21;
    private static final MathContext MC = MathContext.DECIMAL128;
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern TWO_NUMBERS = Pattern.compile("[\\d.]\\s+[\\d.]");

    /** What is wrong with the text, in the player's words. */
    private static final class Problem extends RuntimeException {
        Problem(String why) {
            super(why, null, false, false);
        }
    }

    private final Style style;
    private final String s;
    private int pos;
    private boolean sum;
    /** Whether the value just read is still a percentage. */
    private boolean percent;

    private CalcParser(String text, Style style) {
        this.style = style;
        // checked before anything else reads it: a pasted wall of text costs nothing
        if (text.length() > 4 * style.maxLength) {
            throw tooLong(style);
        }
        String t = text.toLowerCase(Locale.ROOT).replace(",", style == Style.CHAT ? "" : ".");
        if (style == Style.SEARCH && TWO_NUMBERS.matcher(t).find()) {
            throw new Problem("two numbers stand side by side");
        }
        s = SPACES.matcher(t).replaceAll("");
        if (s.length() > style.maxLength) {
            throw tooLong(style);
        }
    }

    private static Problem tooLong(Style style) {
        return new Problem("longer than " + style.maxLength + " characters");
    }

    /** Works {@code text} out. Never throws. */
    public static Result eval(String text, Style style) {
        try {
            CalcParser p = new CalcParser(text == null ? "" : text, style);
            BigDecimal v = p.expr();
            if (p.pos < p.s.length()) {
                throw p.unexpected();
            }
            return new Result(format(v, style.decimals), p.sum, null);
        } catch (RuntimeException e) {
            return new Result(null, false, e instanceof Problem ? e.getMessage() : "too large");
        }
    }

    private static String format(BigDecimal v, int decimals) {
        if (v.precision() - v.scale() > MAX_SHOWN_DIGITS) {
            BigDecimal lead = v.round(new MathContext(7, RoundingMode.HALF_UP));
            int power = lead.precision() - lead.scale() - 1;
            return lead.movePointLeft(power).stripTrailingZeros().toPlainString() + " x 10^" + power;
        }
        return new DecimalFormat("#,##0.#####", DecimalFormatSymbols.getInstance(Locale.ROOT))
                .format(v.setScale(decimals, RoundingMode.HALF_UP));
    }

    private BigDecimal expr() {
        BigDecimal v = term();
        boolean share = percent;
        for (char c = peek(); c == '+' || c == '-'; c = peek()) {
            pos++;
            sum = true;
            BigDecimal right = term();
            if (share && !percent) {
                throw new Problem("put the percent last, as in 2m + 5%");
            }
            if (percent && !share) {
                right = v.multiply(right, MC);
            }
            v = step(c == '+' ? v.add(right, MC) : v.subtract(right, MC));
        }
        percent = share;
        return v;
    }

    private BigDecimal term() {
        BigDecimal v = power();
        while (true) {
            char c = peek();
            boolean share = percent;
            boolean of = s.startsWith("of", pos);
            if (c == '/') {
                pos++;
                BigDecimal by = power();
                if (by.signum() == 0) {
                    throw new Problem("cannot divide by zero");
                }
                v = v.divide(by, MC);
                percent = false;
            } else if (c == '*' || c == 'x' || of || touches(c)) {
                if (of && !share) {
                    throw new Problem("of goes after a percent, as in 5% of 2m");
                }
                pos += of ? 2 : touches(c) ? 0 : 1;
                v = v.multiply(power(), MC);
                percent &= share;
            } else {
                return v;
            }
            sum = true;
            v = step(v);
        }
    }

    /** A value right behind another with no sign between them, where that means times. */
    private boolean touches(char c) {
        return c == '(' || s.startsWith("sqrt", pos) || isNumber(c) && s.charAt(pos - 1) == ')';
    }

    private BigDecimal power() {
        BigDecimal v = unary();
        while (take("^") || take("**")) {
            sum = true;
            v = step(raise(v, style == Style.CHAT ? power() : unary()));
            percent = false;
        }
        return v;
    }

    private BigDecimal unary() {
        char c = peek();
        if (c != '-' && (c != '+' || style == Style.SEARCH)) {
            return postfix();
        }
        pos++;
        sum = true;
        BigDecimal v = unary();
        return c == '-' ? v.negate() : v;
    }

    private BigDecimal postfix() {
        BigDecimal v = primary();
        while (true) {
            char c = peek();
            long unit = s.startsWith("sqrt", pos) ? 0 : unit(c);
            if (c == '%') {
                v = v.movePointLeft(2);
            } else if (c == '!') {
                v = factorial(v);
            } else if (unit > 0) {
                v = v.multiply(BigDecimal.valueOf(unit), MC);
            } else {
                return v;
            }
            pos++;
            sum = true;
            percent = c == '%';
            v = step(v);
        }
    }

    private static long unit(char c) {
        return switch (c) {
            case 'k' -> 1_000L;
            case 'm' -> 1_000_000L;
            case 'b' -> 1_000_000_000L;
            case 't' -> 1_000_000_000_000L;
            case 's' -> 64L;
            case 'e' -> 160L;
            default -> 0L;
        };
    }

    private BigDecimal primary() {
        if (take("(")) {
            BigDecimal v = expr();
            if (!take(")")) {
                throw pos < s.length() ? unexpected() : new Problem("a ) is missing");
            }
            return v;
        }
        percent = false;
        if (take("sqrt")) {
            sum = true;
            BigDecimal v = peek() == '(' ? primary() : unary();
            percent = false;
            if (v.signum() < 0) {
                throw new Problem("a negative number has no square root");
            }
            return step(v.sqrt(MC));
        }
        int start = pos;
        while (isNumber(peek())) {
            pos++;
        }
        if (start == pos) {
            throw noNumber();
        }
        String number = s.substring(start, pos);
        try {
            return new BigDecimal(number);
        } catch (NumberFormatException e) {
            throw new Problem(number + " is not a number");
        }
    }

    private static BigDecimal factorial(BigDecimal v) {
        if (v.signum() < 0) {
            throw new Problem("a negative number has no factorial");
        }
        if (!isWhole(v)) {
            throw new Problem("factorials need a whole number");
        }
        if (v.compareTo(BigDecimal.valueOf(MAX_FACTORIAL)) > 0) {
            throw new Problem("too large, factorials stop at " + MAX_FACTORIAL + "!");
        }
        BigDecimal product = BigDecimal.ONE;
        for (int i = v.intValueExact(); i > 1; i--) {
            product = product.multiply(BigDecimal.valueOf(i), MC);
        }
        return product;
    }

    private static BigDecimal raise(BigDecimal base, BigDecimal power) {
        if (power.signum() == 0) {
            return BigDecimal.ONE;
        }
        if (base.signum() == 0) {
            if (power.signum() < 0) {
                throw new Problem("cannot divide by zero");
            }
            return base;
        }
        // the answer's length, known before it is worked out
        double digits = power.doubleValue() * (Math.log10(base.unscaledValue().abs().doubleValue()) - base.scale());
        if (digits > MAX_DIGITS) {
            throw new Problem("too large");
        }
        if (digits < -MAX_DIGITS) {
            return BigDecimal.ZERO;
        }
        boolean whole = isWhole(power);
        if (whole && power.abs().compareTo(MAX_WHOLE_POWER) <= 0) {
            return base.pow(power.intValueExact(), MC);
        }
        if (!whole && base.signum() < 0) {
            throw new Problem("a negative number only takes whole powers");
        }
        double v = Math.pow(base.doubleValue(), power.doubleValue());
        if (Double.isInfinite(v)) {
            throw new Problem("too large");
        }
        return BigDecimal.valueOf(v);
    }

    /** Every worked-out value passes here: bounded, and rounded where the search bar rounds. */
    private BigDecimal step(BigDecimal v) {
        int digits = v.precision() - v.scale();
        if (v.signum() == 0 || digits < -MAX_DIGITS) {
            return BigDecimal.ZERO;
        }
        if (digits > MAX_DIGITS) {
            throw new Problem("too large");
        }
        return style == Style.SEARCH && v.scale() > style.decimals ? v.setScale(style.decimals, RoundingMode.HALF_UP) : v;
    }

    private static boolean isWhole(BigDecimal v) {
        return v.signum() == 0 || v.stripTrailingZeros().scale() <= 0;
    }

    private static boolean isNumber(char c) {
        return Character.isDigit(c) || c == '.';
    }

    /** The next character, 0 at the end. */
    private char peek() {
        return pos < s.length() ? s.charAt(pos) : 0;
    }

    private boolean take(String t) {
        boolean here = s.startsWith(t, pos);
        pos += here ? t.length() : 0;
        return here;
    }

    /** Where a number should start. */
    private Problem noNumber() {
        char c = peek();
        return c == 0 ? new Problem("a number is missing at the end")
                : "+-*/x^)!%".indexOf(c) >= 0 ? new Problem("a number is missing before " + c) : unreadable();
    }

    /** Where a sign, a bracket or the end should be. */
    private Problem unexpected() {
        if (peek() == ')') {
            return new Problem("a ( is missing");
        }
        if (!isNumber(peek())) {
            return unreadable();
        }
        return new Problem(s.charAt(pos - 1) == '%' ? "% is a percentage here, as in 10% of 3"
                : "a + - * or / is missing before " + peek());
    }

    /** Names the whole word around {@link #pos}, or the one character there. */
    private Problem unreadable() {
        int from = pos;
        int to = pos + 1;
        if (Character.isLetter(peek())) {
            while (from > 0 && Character.isLetter(s.charAt(from - 1))) {
                from--;
            }
            while (to < s.length() && Character.isLetter(s.charAt(to))) {
                to++;
            }
        }
        return new Problem("cannot read \"" + s.substring(from, to) + "\"");
    }
}
