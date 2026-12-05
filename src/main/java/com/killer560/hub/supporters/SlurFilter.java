package com.killer560.hub.supporters;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Client-side recheck of supporter display names (the relay also rejects them). A hit falls back to the real IGN.
 * <p>
 * Normalization: lower-case, leetspeak folded to letters, non-letters stripped, repeated letters collapsed. Matching
 * is "contains" for 4+ letters, whole-token only for shorter entries.
 */
public final class SlurFilter {

    // Deliberately small (obvious cases only); entries are normalized at class init to match the checked name.
    private static final Set<String> WORDS = normaliseAll(Set.of(
            "nigger", "nigga", "faggot", "fag", "retard", "retarded", "tranny", "chink", "spic", "kike",
            "wetback", "coon", "gook", "dyke", "beaner", "cracker", "paki", "cunt"
    ));

    private SlurFilter() {
    }

    /** Checks the raw text and the painted text (codes colorized then dropped): a reset code can hide a slur in the raw one. */
    public static boolean isBlocked(String rawName) {
        if (rawName == null || rawName.isEmpty()) return false;
        if (hits(normalise(rawName))) return true;
        String visible = com.killer560.hub.namechanger.NameColor.plain(SupportersFeature.colorize(rawName));
        return hits(normalise(visible));
    }

    private static boolean hits(String norm) {
        if (norm.isEmpty()) return false;
        for (String word : WORDS) {
            boolean hit = word.length() <= 3 ? norm.equals(word) : norm.contains(word);
            if (hit) return true;
        }
        return false;
    }

    private static Set<String> normaliseAll(Set<String> words) {
        return words.stream().map(SlurFilter::normalise).collect(Collectors.toUnmodifiableSet());
    }

    private static String normalise(String s) {
        String lower = s.toLowerCase(Locale.ROOT);
        StringBuilder letters = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char folded = foldLeet(lower.charAt(i));
            if (folded >= 'a' && folded <= 'z') {
                letters.append(folded);
            }
        }
        StringBuilder collapsed = new StringBuilder(letters.length());
        char last = 0;
        for (int i = 0; i < letters.length(); i++) {
            char c = letters.charAt(i);
            if (c != last) {
                collapsed.append(c);
                last = c;
            }
        }
        return collapsed.toString();
    }

    private static char foldLeet(char c) {
        return switch (c) {
            case '0' -> 'o';
            case '1', '!', '|' -> 'i';
            case '3' -> 'e';
            case '4', '@' -> 'a';
            case '5', '$' -> 's';
            case '7', '+' -> 't';
            case '8' -> 'b';
            case '9' -> 'g';
            default -> c;
        };
    }
}
