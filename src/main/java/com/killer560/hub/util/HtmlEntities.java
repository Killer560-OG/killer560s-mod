package com.killer560.hub.util;

/** Decodes the HTML/XML entities web text arrives with ({@code &apos;}, {@code &#x27;}, {@code &amp;apos;}). */
public final class HtmlEntities {

    private HtmlEntities() {
    }

    /** Never null for non-null text; decodes twice at most, for double-encoded text. */
    public static String decode(String s) {
        if (s == null || s.indexOf('&') < 0) return s;
        String once = pass(s);
        return once.equals(s) ? s : pass(once);
    }

    private static String pass(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int end = c == '&' ? s.indexOf(';', i + 1) : -1;
            int cp = end < 0 || end - i > 10 ? -1 : codePoint(s.substring(i + 1, end));
            if (cp < 0) {
                out.append(c);
            } else {
                out.appendCodePoint(cp);
                i = end;
            }
        }
        return out.toString();
    }

    /** The character an entity's name stands for, or -1 to leave it as written (unknown, control or section sign). */
    private static int codePoint(String name) {
        switch (name) {
            case "amp": return '&';
            case "apos": return '\'';
            case "quot": return '"';
            case "lt": return '<';
            case "gt": return '>';
            case "nbsp": return ' ';
            default:
        }
        if (name.length() < 2 || name.charAt(0) != '#') return -1;
        boolean hex = name.charAt(1) == 'x' || name.charAt(1) == 'X';
        try {
            int cp = Integer.parseInt(name.substring(hex ? 2 : 1), hex ? 16 : 10);
            if (cp == 160) return ' ';
            return Character.isValidCodePoint(cp) && !Character.isISOControl(cp) && cp != 0xA7
                    && (cp < 0xD800 || cp > 0xDFFF) ? cp : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
