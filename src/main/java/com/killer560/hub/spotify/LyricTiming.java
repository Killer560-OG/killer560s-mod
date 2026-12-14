package com.killer560.hub.spotify;

import com.killer560.hub.util.HtmlEntities;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which word of a lyric line is being sung, for the Spotify HUD's highlight.
 *
 * <p>LRC has one timestamp per line; enhanced LRC adds a {@code <mm:ss.xx>} tag per word. An untagged line's time is
 * shared out by {@link #weight} (an estimate), running to the next line's timestamp but capped at
 * {@link #MAX_SECONDS_PER_WORD} a word so an instrumental gap is not spread over the words.
 *
 * <p>No Minecraft types.
 */
public final class LyricTiming {

    /** An enhanced-LRC word tag, {@code <01:02.34>}; digits bounded since the text is from the web. */
    private static final Pattern WORD_TAG = Pattern.compile("<(\\d{1,3}):(\\d{1,2}(?:\\.\\d{1,3})?)>");

    static final double MAX_SECONDS_PER_WORD = 0.75;

    static final double LETTER_WEIGHT = 0.1;

    private LyricTiming() {
    }

    /** One parsed line; {@code wordStarts} is null when the line had no word tags. */
    public record Parsed(String text, List<String> words, double[] wordStarts, double[] weights) {
        /** Every lyrics source builds its lines here; entities are decoded per word, so word times stay aligned. */
        public Parsed(String text, List<String> words, double[] wordStarts) {
            this(HtmlEntities.decode(text), words.stream().map(HtmlEntities::decode).toList(), wordStarts, null);
        }

        public Parsed {
            if (weights == null) weights = LyricTiming.weights(words);
        }

        public boolean timed() { return wordStarts != null; }
    }

    private static double[] weights(List<String> words) {
        double[] w = new double[words.size()];
        for (int i = 0; i < w.length; i++) {
            w[i] = weight(words.get(i));
        }
        return w;
    }

    /** How long a word takes to sing, relative to the others in its line: syllables plus {@link #LETTER_WEIGHT} a letter. */
    public static double weight(String word) {
        int letters = 0;
        for (int i = 0; i < word.length(); i++) {
            if (Character.isLetterOrDigit(word.charAt(i))) {
                letters++;
            }
        }
        return syllables(word) + LETTER_WEIGHT * letters;
    }

    /** Syllables by vowel groups, silent final e/ed/es removed; {@code n't} adds one after a consonant. At least 1. */
    public static int syllables(String raw) {
        String w = raw.toLowerCase(java.util.Locale.ROOT).replace((char) 0x2019, '\'');
        StringBuilder keep = new StringBuilder(w.length());
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            if ((c >= 'a' && c <= 'z') || c == '\'') {
                keep.append(c);
            }
        }
        w = keep.toString();
        int extra = 0;
        if (w.endsWith("n't")) {
            String base = w.substring(0, w.length() - 3);
            if (!base.isEmpty() && !vowel(base, base.length() - 1)) {
                extra = 1;
            }
            w = base;
        } else {
            int ap = w.indexOf('\'');
            if (ap > 0) {
                String suffix = w.substring(ap + 1);
                if (suffix.equals("s") || suffix.equals("re") || suffix.equals("ll") || suffix.equals("ve")
                        || suffix.equals("d") || suffix.equals("m")) {
                    w = w.substring(0, ap);
                }
            }
        }
        w = w.replace("'", "");
        if (w.isEmpty()) return Math.max(1, extra);
        int count = 0;
        boolean prevVowel = false;
        for (int i = 0; i < w.length(); i++) {
            boolean v = vowel(w, i);
            if (v && !prevVowel) {
                count++;
            }
            prevVowel = v;
        }
        int n = w.length();
        if (count > 1 && n > 2) {
            if (w.endsWith("e") && !w.endsWith("ee") && !(w.endsWith("le") && !vowel(w, n - 3))
                    && !vowel(w, n - 2)) {
                count--;                                    // make, love, fire
            } else if (w.endsWith("ed") && n > 3 && !vowel(w, n - 3) && "td".indexOf(w.charAt(n - 3)) < 0) {
                count--;                                    // loved, turned (but wanted, needed keep it)
            } else if (w.endsWith("es") && n > 3 && !vowel(w, n - 3) && "sxzcgh".indexOf(w.charAt(n - 3)) < 0) {
                count--;                                    // loves, times (but boxes, places, wishes keep it)
            }
        }
        return Math.max(1, count) + extra;
    }

    private static boolean vowel(String w, int i) {
        if (i < 0 || i >= w.length()) return false;
        char c = w.charAt(i);
        return c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u' || (c == 'y' && i > 0);
    }

    /** Seconds per word of an untimed line: the span shared by {@link #weight}, excess over the cap going to the other words. */
    public static double[] shares(Parsed line, double lineStart, double lineEnd) {
        int n = line.words().size();
        double[] out = new double[n];
        if (n == 0) return out;
        double cap = n * MAX_SECONDS_PER_WORD;
        double span = (Double.isNaN(lineEnd) || lineEnd <= lineStart) ? cap : Math.min(lineEnd - lineStart, cap);
        double[] w = line.weights();
        boolean[] capped = new boolean[n];
        double remaining = span;
        boolean changed = true;
        while (changed) {
            changed = false;
            double free = 0;
            for (int i = 0; i < n; i++) {
                if (!capped[i]) {
                    free += w[i];
                }
            }
            if (free <= 0) break;
            for (int i = 0; i < n; i++) {
                if (!capped[i]) {
                    out[i] = remaining * w[i] / free;
                }
            }
            for (int i = 0; i < n; i++) {
                if (!capped[i] && out[i] > MAX_SECONDS_PER_WORD + 1e-9) {
                    capped[i] = true;
                    out[i] = MAX_SECONDS_PER_WORD;
                    remaining -= MAX_SECONDS_PER_WORD;
                    changed = true;
                }
            }
        }
        return out;
    }

    /** Index of the last entry of {@code n} whose start ({@code startOf}) is at or before {@code t}, or -1. */
    public static int lineAt(java.util.function.IntToDoubleFunction startOf, int n, double t) {
        int idx = -1;
        for (int i = 0; i < n; i++) {
            if (startOf.applyAsDouble(i) <= t) {
                idx = i;
            } else {
                break;
            }
        }
        return idx;
    }

    /** Parses a line's text (after its {@code [mm:ss.xx]} line tag); {@code lineStart} fills an untagged first word. */
    public static Parsed parse(String raw, double lineStart) {
        String s = raw == null ? "" : raw;
        Matcher m = WORD_TAG.matcher(s);
        if (!m.find()) {
            String text = collapse(s);
            return new Parsed(text, split(text), null);
        }
        StringBuilder plain = new StringBuilder(s.length());
        List<Double> starts = new ArrayList<>();
        double pending = Double.NaN;
        boolean inWord = false;
        int i = 0;
        m.reset();
        while (i < s.length()) {
            if (m.find(i) && m.start() == i) {
                // A tag between words times the next word; one inside a word (syllable timing) is ignored.
                if (!inWord) {
                    pending = Integer.parseInt(m.group(1)) * 60 + Double.parseDouble(m.group(2));
                }
                i = m.end();
                continue;
            }
            char c = s.charAt(i++);
            if (Character.isWhitespace(c)) {
                if (inWord) {
                    plain.append(' ');
                }
                inWord = false;
                continue;
            }
            if (!inWord) {
                double prev = starts.isEmpty() ? lineStart : starts.get(starts.size() - 1);
                starts.add(Double.isNaN(pending) ? prev : pending);
                pending = Double.NaN;
                inWord = true;
            }
            plain.append(c);
        }
        String text = plain.toString().trim();
        List<String> words = split(text);
        if (words.size() != starts.size()) {
            return new Parsed(text, words, null);
        }
        double[] out = new double[starts.size()];
        for (int k = 0; k < out.length; k++) {
            out[k] = starts.get(k);
        }
        return new Parsed(text, words, out);
    }

    /** Index of the word being sung at {@code t}, or -1 before the line; a NaN or early {@code lineEnd} means unknown. */
    public static int wordAt(Parsed line, double lineStart, double lineEnd, double t) {
        int n = line.words().size();
        if (n == 0 || t < lineStart) return -1;
        if (line.timed()) {
            double[] st = line.wordStarts();
            int idx = -1;
            for (int k = 0; k < st.length; k++) {
                if (st[k] <= t) {
                    idx = k;
                } else {
                    break;
                }
            }
            return idx;
        }
        double[] share = shares(line, lineStart, lineEnd);
        double end = lineStart;
        for (int k = 0; k < n; k++) {
            end += share[k];
            if (t < end) return k;
        }
        return n - 1;
    }

    private static String collapse(String s) { return s.trim().replaceAll("\\s+", " "); }

    private static List<String> split(String text) {
        if (text.isEmpty()) return List.of();
        return List.of(text.split(" "));
    }
}
