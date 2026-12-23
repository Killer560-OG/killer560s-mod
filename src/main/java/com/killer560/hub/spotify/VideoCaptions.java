package com.killer560.hub.spotify;

import com.killer560.hub.spotify.LyricsEngine.LyricLine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Video Captions: the step after the lyric databases. When they have no synced lyrics for what is playing, each
 * {@link Source} is asked for the timed captions of the video with that title, channel and length, and the captions
 * become lyric lines. Blocking: the lyrics thread only.
 *
 * <p>An answer is kept per title, channel and length, a miss too. A lookup that failed is not asked again for
 * {@link #RETRY_MS}, and after {@link #REST_AFTER} failures in a row nothing is asked for {@link #REST_MS}: a site that
 * changed its answers costs a few requests, not one per video.
 */
final class VideoCaptions {

    /** One site's captions. */
    interface Source {
        /**
         * The captions of the video that {@link #sameVideo matches}, in {@code language} when the site has them; empty
         * when it has no such video or the video has no captions.
         *
         * @throws Exception when the site could not be read: the lookup counts as failed
         */
        List<Cue> cues(String channel, String title, double seconds, String language) throws Exception;
    }

    /**
     * One caption as a site shows it, times in seconds. {@code text} may hold several rows (a roll-up caption repeats
     * rows of the one before); {@code wordStarts} is null, or one start for each space-separated word of {@code text}.
     */
    record Cue(double start, double end, String text, double[] wordStarts) {
    }

    private record Answer(List<LyricLine> lines, long retryAtMs) {
    }

    private static final List<Source> SOURCES = List.of(new YouTubeCaptions());

    static final long RETRY_MS = 10 * 60_000L;
    static final long REST_MS = 30 * 60_000L;
    static final int REST_AFTER = 3;
    /** A caption that left the screen this long before the next one starts is followed by an empty line. */
    static final double GAP_SECONDS = 4.0;
    private static final int MAX_ENTRIES = 64;
    /** Across every kept answer: hours of speech are thousands of lines. */
    private static final int MAX_LINES = 40_000;

    /** Oldest use first. Guards {@link #failures} and {@link #restUntilMs} too. */
    private static final Map<String, Answer> CACHE = new LinkedHashMap<>(16, 0.75f, true);
    private static int failures;
    private static long restUntilMs;

    private static final Pattern SPACES = Pattern.compile("[\\s\\u200b-\\u200d\\ufeff]+");

    private VideoCaptions() {
    }

    /** The caption lines for what is playing, or none (not found, no captions, or the lookup failed). */
    static List<LyricLine> find(String channel, String title, double seconds) {
        String key = key(channel) + "|" + key(title) + "|" + Math.round(seconds);
        long now = System.currentTimeMillis();
        synchronized (CACHE) {
            Answer kept = CACHE.get(key);
            if (kept != null && (kept.retryAtMs() == 0 || now < kept.retryAtMs())) {
                return kept.lines();
            }
            if (now < restUntilMs) {
                return List.of();
            }
        }
        List<LyricLine> lines = List.of();
        String failed = null;
        for (Source source : SOURCES) {
            try {
                lines = lines(source.cues(channel, title, seconds, Locale.getDefault().getLanguage()));
            } catch (Exception e) {
                failed = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            if (!lines.isEmpty()) {
                break;
            }
        }
        boolean retry = lines.isEmpty() && failed != null;
        synchronized (CACHE) {
            failures = retry ? failures + 1 : 0;
            if (failures >= REST_AFTER) {
                failures = 0;
                restUntilMs = now + REST_MS;
            }
            CACHE.put(key, new Answer(lines, retry ? now + RETRY_MS : 0));
            int total = 0;
            for (Answer a : CACHE.values()) {
                total += a.lines().size();
            }
            Iterator<Answer> oldest = CACHE.values().iterator();
            while (CACHE.size() > 1 && (CACHE.size() > MAX_ENTRIES || total > MAX_LINES)) {
                total -= oldest.next().lines().size();
                oldest.remove();
            }
        }
        SpotifyLyricsFeature.LOGGER.info("Captions for '{}' by '{}': {}", title, channel, retry
                ? "lookup failed (" + failed + "), not asked again for " + RETRY_MS / 60_000 + " min"
                : lines.isEmpty() ? "none found" : lines.size() + " line(s)");
        return lines;
    }

    /**
     * Whether a site's video is the one playing: the same title and channel once both are reduced to their letters and
     * digits, and a length within {@code slack} seconds. Another video's captions are worse than none, so nothing looser.
     */
    static boolean sameVideo(String channel, String title, double seconds, String gotChannel, String gotTitle,
                             double gotSeconds, double slack) {
        String wantTitle = key(title);
        String wantChannel = channelKey(channel);
        return !wantTitle.isEmpty() && !wantChannel.isEmpty() && wantTitle.equals(key(gotTitle))
                && wantChannel.equals(channelKey(gotChannel)) && seconds > 0 && Math.abs(gotSeconds - seconds) <= slack;
    }

    private static String key(String name) {
        return name == null ? "" : LyricsEngine.words(name.toLowerCase(Locale.ROOT)).replace(" ", "");
    }

    private static String channelKey(String channel) {
        return channel == null ? "" : key(LyricsEngine.CHANNEL.matcher(channel.trim()).replaceAll(""));
    }

    /**
     * Captions as lyric lines, in time order: a line per caption, its rows joined; the rows a roll-up caption repeats
     * from the one before are dropped, and a long silence gets an empty line so the last caption does not stay up through it.
     */
    static List<LyricLine> lines(List<Cue> cues) {
        List<Cue> sorted = new ArrayList<>(cues);
        sorted.sort(Comparator.comparingDouble(Cue::start));
        List<LyricLine> out = new ArrayList<>();
        List<String> before = List.of();
        double end = 0;
        for (Cue cue : sorted) {
            List<String> rows = new ArrayList<>();
            for (String row : cue.text().split("\n")) {
                row = SPACES.matcher(row.replace(">>", " ")).replaceAll(" ").trim();
                if (!row.isEmpty()) {
                    rows.add(row);
                }
            }
            int repeated = repeated(before, rows);
            before = rows;
            if (rows.isEmpty()) {
                continue;
            }
            if (repeated == rows.size()) {
                repeated = 0;   // the same words said again, not a roll-up
            }
            if (!out.isEmpty() && cue.start() - end > GAP_SECONDS) {
                out.add(line(end, "", null));
            }
            String text = String.join(" ", rows.subList(repeated, rows.size()));
            out.add(line(cue.start(), text, repeated == 0 ? cue.wordStarts() : null));
            end = Math.max(end, cue.end());
        }
        if (!out.isEmpty() && end > out.get(out.size() - 1).timeSeconds()) {
            out.add(line(end, "", null));
        }
        return List.copyOf(out);
    }

    /** How many of {@code rows}' first rows are the last rows of {@code before}. */
    private static int repeated(List<String> before, List<String> rows) {
        for (int n = Math.min(before.size(), rows.size()); n > 0; n--) {
            if (before.subList(before.size() - n, before.size()).equals(rows.subList(0, n))) {
                return n;
            }
        }
        return 0;
    }

    private static LyricLine line(double start, String text, double[] wordStarts) {
        List<String> words = text.isEmpty() ? List.of() : List.of(text.split(" "));
        LyricTiming.Parsed parsed = new LyricTiming.Parsed(text, words,
                wordStarts != null && wordStarts.length == words.size() ? wordStarts : null);
        return new LyricLine(start, parsed.text(), parsed);
    }
}
