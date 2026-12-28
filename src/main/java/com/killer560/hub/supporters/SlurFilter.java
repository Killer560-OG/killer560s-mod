package com.killer560.hub.supporters;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Client-side recheck of supporter display names (the relay also rejects them). A hit falls back to the real IGN.
 * <p>
 * Normalization: lower-case, leetspeak folded to letters, non-letters stripped, repeated letters collapsed. Matching
 * is "contains" for 4+ letters, whole-token only for shorter entries.
 */
public final class SlurFilter {

    // Deliberately small (obvious cases only); entries are normalized at class init to match the checked name.
    private static final Set<String> LIST = Set.of(
            "nigger", "nigga", "faggot", "fag", "retard", "retarded", "tranny", "chink", "spic", "kike",
            "wetback", "coon", "gook", "dyke", "beaner", "cracker", "paki", "cunt"
    );
    private static final Set<String> WORDS = normaliseAll(LIST);

    /**
     * For a sentence: whole words only, each letter at least as often in a row as in the entry (so Pakistan, spicy, Niger and
     * raccoon stay), a plural s, and a word spelled out in single letters.
     */
    private static final Pattern LINE = Pattern.compile(LIST.stream().map(w -> w.replaceAll("((.)\\2*)", "$1+"))
            .collect(Collectors.joining("|", "(?:", ")s?")));
    private static final Pattern NOT_WORD = Pattern.compile("[^\\p{L}\\p{N}@$!|+]+");
    private static final Pattern EDGE = Pattern.compile("^[!|+]+|[!|+]+$");

    private SlurFilter() {
    }

    /** Checks the raw text and the painted text (codes colorized then dropped): a reset code can hide a slur in the raw one. */
    public static boolean isBlocked(String rawName) {
        if (rawName == null || rawName.isEmpty()) return false;
        if (hits(normalise(rawName))) return true;
        String visible = com.killer560.hub.namechanger.NameColor.plain(SupportersFeature.colorize(rawName));
        return hits(normalise(visible));
    }

    /** Whether a chat line has a listed word in it. */
    public static boolean isBlockedLine(String line) {
        if (line == null) return false;
        StringBuilder spelled = new StringBuilder();
        for (String raw : NOT_WORD.split(line)) {
            String word = fold(EDGE.matcher(raw).replaceAll(""));
            if (word.length() == 1) {
                spelled.append(word);
                continue;
            }
            if (LINE.matcher(word).matches() || LINE.matcher(spelled).matches()) return true;
            if (!word.isEmpty()) spelled.setLength(0);
        }
        return LINE.matcher(spelled).matches();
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

    /** Lower-case letters only, leetspeak folded. */
    private static String fold(String s) {
        String lower = s.toLowerCase(Locale.ROOT);
        StringBuilder letters = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char folded = foldLeet(lower.charAt(i));
            if (folded >= 'a' && folded <= 'z') {
                letters.append(folded);
            }
        }
        return letters.toString();
    }

    private static String normalise(String s) {
        String letters = fold(s);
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
