package com.killer560.hub.spotify;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Some lyrics sources arrive with words already starred ("sh*t"), whatever the player's censor setting. The hidden
 * letters are taken back from another version's text of the same song; words are never invented.
 */
final class StarredWords {

    private static final Pattern STARRED = Pattern.compile("\\p{L}\\*+\\p{L}|\\p{L}\\*{2,}|\\*{3,}");

    private StarredWords() {
    }

    static boolean starred(String s) { return STARRED.matcher(s).find(); }

    /**
     * {@code lines} with starred words filled from {@code sources} (best first), timing kept. A line that cannot be
     * filled is swapped for the lines of the first {@code sameVersion} source that has its span unstarred.
     */
    static List<LyricsEngine.LyricLine> restore(List<LyricsEngine.LyricLine> lines,
            List<LyricsEngine.Candidate> sources, java.util.function.Predicate<LyricsEngine.Candidate> sameVersion) {
        if (lines.stream().noneMatch(l -> starred(l.text()))) return lines;
        List<LyricsEngine.LyricLine> out = new ArrayList<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            LyricsEngine.LyricLine line = lines.get(i);
            if (!starred(line.text())) {
                out.add(line);
                continue;
            }
            double start = line.timeSeconds();
            double end = i + 1 < lines.size() ? lines.get(i + 1).timeSeconds() : start + 8;
            List<String> words = new ArrayList<>(line.parsed().words());
            for (LyricsEngine.Candidate c : sources) {
                if (words.stream().noneMatch(StarredWords::starred)) break;
                fill(words, within(c.lines(), start - 4, end + 1));
            }
            if (words.stream().anyMatch(StarredWords::starred)) {
                List<LyricsEngine.LyricLine> swap = sources.stream().filter(sameVersion)
                        .map(c -> within(c.lines(), start - 0.75, end - 0.75))
                        .filter(s -> !s.isEmpty() && s.stream().noneMatch(l -> starred(l.text())))
                        .findFirst().orElse(null);
                if (swap != null) {
                    out.addAll(swap);
                    continue;
                }
            }
            String text = String.join(" ", words);
            out.add(new LyricsEngine.LyricLine(start, text,
                    new LyricTiming.Parsed(text, List.copyOf(words), line.parsed().wordStarts(), null)));
        }
        return List.copyOf(out);
    }

    private static List<LyricsEngine.LyricLine> within(List<LyricsEngine.LyricLine> lines, double from, double to) {
        return lines.stream().filter(l -> l.timeSeconds() >= from && l.timeSeconds() < to && !l.text().isBlank())
                .toList();
    }

    /** Aligns the line's words with the source's (longest common run in order) and fills the starred ones it pairs. */
    private static void fill(List<String> words, List<LyricsEngine.LyricLine> source) {
        List<String> real = new ArrayList<>();
        for (LyricsEngine.LyricLine l : source) {
            for (String w : l.parsed().words()) {
                String k = key(w);
                if (!k.isEmpty() && k.indexOf('*') < 0) real.add(k);
            }
        }
        int n = words.size();
        int m = real.size();
        String[] keys = words.stream().map(StarredWords::key).toArray(String[]::new);
        int[][] best = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                best[i][j] = fits(keys[i], real.get(j)) ? best[i + 1][j + 1] + 1 : Math.max(best[i + 1][j], best[i][j + 1]);
            }
        }
        for (int i = 0, j = 0; i < n && j < m;) {
            if (fits(keys[i], real.get(j))) {
                if (starred(words.get(i))) words.set(i, unmask(words.get(i), real.get(j)));
                i++;
                j++;
            } else if (best[i + 1][j] >= best[i][j + 1]) {
                i++;
            } else {
                j++;
            }
        }
    }

    /** Lowercase letters, digits and stars. */
    private static String key(String word) {
        return word.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}*]", "");
    }

    /** A star stands for any one letter; "f**king" also takes "fuckin'". */
    private static boolean fits(String mask, String real) {
        int n = real.length();
        if (mask.isEmpty() || (n != mask.length() && !(n == mask.length() - 1 && mask.endsWith("g")))) return false;
        for (int i = 0; i < n; i++) {
            if (mask.charAt(i) != '*' && mask.charAt(i) != real.charAt(i)) return false;
        }
        return true;
    }

    private static String unmask(String word, String real) {
        boolean caps = word.codePoints().filter(Character::isLetter).count() > 1
                && word.equals(word.toUpperCase(Locale.ROOT));
        StringBuilder out = new StringBuilder(word);
        for (int i = 0, k = 0; i < out.length(); i++) {
            char c = out.charAt(i);
            if (c == '*' && k < real.length()) {
                out.setCharAt(i, caps ? Character.toUpperCase(real.charAt(k)) : real.charAt(k));
            }
            if (c == '*' || Character.isLetterOrDigit(c)) k++;
        }
        return out.toString();
    }
}
