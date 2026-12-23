package com.killer560.hub.spotify;

import com.killer560.hub.util.HtmlEntities;
import com.killer560.hub.util.ModNet;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns "what is playing" into "which lyric line is now", in-process.
 *
 * <p>Now-playing comes from {@link SpotifyDesktopSource} only; the lyrics come from lrclib.net (no key).
 */
public final class LyricsEngine {

    private static final String LRCLIB_URL = ModNet.url("lrclib", "https://lrclib.net/api/search");
    private static final String LRCLIB_GET_URL = ModNet.url("lrclib", "https://lrclib.net/api/get");
    private static final Pattern LRC_LINE = Pattern.compile("\\[(\\d+):(\\d+\\.\\d+)](.*)");

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private String currentLyric = "";
    private boolean currentIsTransition = false;
    private String lastTrackKey = null;
    private String lastTrackTitle = null;
    private List<LyricLine> syncedLyrics = List.of();
    private long transitionMessageUntilMs = 0;

    /**
     * The lyric clock: stops when Spotify pauses (the window title shows it) and snaps to Spotify's real position when
     * {@link SpotifyMediaSession} reports one (see {@link PlaybackClock#follow}); otherwise a stopwatch from the track change.
     */
    private final PlaybackClock clock = new PlaybackClock();
    /** Wall time of the last track change or resume; an older media-session reading is not believed. */
    private long lastEventMs = 0;
    /** Wall time the clock last stopped for a pause: a playing reading taken after it is the resume. */
    private long pausedAtMs = 0;
    private boolean titlePaused;
    /** Whether the clock has been set from Spotify's real position at least once on this track. */
    private boolean positionFromSpotify = false;

    /** Kept through a pause so the HUD can still name the track. */
    private String lastArtist = "";
    private String lastTitle = "";
    /** The names lyrics are looked up and matched by ({@link #lookupNames} of the shown ones). */
    private String matchArtist = "";
    private String matchTitle = "";
    private boolean lastWasAd = false;
    /** Spotify's own length for the current track (media session), seconds, or 0 when unknown. */
    private double spotifyDurationSeconds = 0;
    /** The chosen lyrics' lrclib {@code duration} in seconds, or 0 when it gave none. */
    private double durationSeconds = 0;
    /** Whether lrclib has answered for the current track (with or without lyrics). */
    private boolean lyricsAnswered = false;
    /** Every lrclib version of the current track with synced lyrics, best name match first. */
    private List<Candidate> candidates = List.of();
    /** lrclib had synced lyrics, but none is the length Spotify says this recording is. */
    private boolean versionMismatch = false;
    /** The nearest wrong-version length, seconds, for the HUD's note (0 when none). */
    private double mismatchSeconds = 0;
    private boolean durationLookupTried = false;

    /** Max length difference for two listings to be the same recording (remixes and radio edits differ by more). */
    static final double SAME_VERSION_SECONDS = 2.0;

    record Candidate(String artist, String title, double durationSeconds, List<LyricLine> lines) {
    }

    /** {@code parsed} carries the line's words and, for an enhanced-LRC line, each word's start. */
    public record LyricLine(double timeSeconds, String text, LyricTiming.Parsed parsed) {
    }

    /**
     * What the Spotify HUD draws, published whole by the poll thread and read lock-free by the render thread. The clock
     * is kept as its two parts so the HUD can run it every frame.
     *
     * @param playingSinceMs     wall time playback last resumed, or 0 while paused
     * @param durationSeconds    Spotify's length when known, else lrclib's, else 0
     * @param lines              the synced lines (immutable); empty when unknown, none, or for another version
     * @param mismatchSeconds    the nearest wrong-version length, for the HUD's note
     * @param positionFromSpotify the clock was set from Spotify's real position (false: a stopwatch)
     */
    public record Snapshot(NowPlaying.Kind kind, String artist, String title, long playedMs, long playingSinceMs,
                           double durationSeconds, List<LyricLine> lines, boolean lyricsAnswered,
                           boolean versionMismatch, double mismatchSeconds, boolean positionFromSpotify) {

        public static final Snapshot NONE =
                new Snapshot(NowPlaying.Kind.PAUSED, "", "", 0, 0, 0, List.of(), false, false, 0, false);

        /** Seconds played of this track at wall time {@code nowMs}, pauses excluded. */
        public double elapsedSeconds(long nowMs) {
            return (playedMs + (playingSinceMs == 0 ? 0 : Math.max(0, nowMs - playingSinceMs))) / 1000.0;
        }

        public boolean hasTrack() { return !title.isEmpty(); }

        /** Index of the line being sung at {@code seconds}, or -1 before the first. */
        public int lineAt(double seconds) { return LyricTiming.lineAt(i -> lines.get(i).timeSeconds(), lines.size(), seconds); }

        /** Where line {@code i} ends: the next line's start, else the track's end, else NaN. */
        public double lineEnd(int i) {
            if (i + 1 < lines.size()) return lines.get(i + 1).timeSeconds();
            return durationSeconds > 0 ? durationSeconds : Double.NaN;
        }
    }

    private volatile Snapshot snapshot = Snapshot.NONE;

    /** The latest {@link Snapshot}; any thread, never null. */
    public Snapshot snapshot() { return snapshot; }

    /** Publishes the current state as a {@link Snapshot}. Caller holds the lock. */
    private void publish(NowPlaying.Kind kind) {
        if (lastTrackKey == null) {
            snapshot = Snapshot.NONE;
            return;
        }
        NowPlaying.Kind shown = kind == NowPlaying.Kind.PAUSED ? kind
                : (lastWasAd ? NowPlaying.Kind.AD : NowPlaying.Kind.TRACK);
        double length = spotifyDurationSeconds > 0 ? spotifyDurationSeconds : durationSeconds;
        // Still looking while the captions are asked for, so the HUD does not say "none" in between.
        snapshot = new Snapshot(shown, lastArtist, lastWasAd ? "" : lastTitle, clock.playedMs(), clock.sinceMs(), length,
                syncedLyrics, lyricsAnswered && !captionsPending, versionMismatch, mismatchSeconds, positionFromSpotify);
    }

    /**
     * Picks which lrclib version's lines are used (caller holds the lock). The title and window give no full artist list,
     * so the LENGTH tells recordings apart: a version needs a matching title, the artist, and a length within
     * {@link #SAME_VERSION_SECONDS}. With none the lines are dropped and the HUD says why.
     */
    private void choose() {
        if (wordTimedLines != null) {
            // Kugou's word-timed lines win over lrclib's line times.
            Choice lrc = chooseFrom(candidates, matchArtist, matchTitle, spotifyDurationSeconds);
            syncedLyrics = unstarred(lrc.pick() == null || lrc.mismatch() ? wordTimedLines
                    : onto(wordTimedLines, lrc.pick().lines()), lrc.pick());
            durationSeconds = spotifyDurationSeconds;
            versionMismatch = false;
            mismatchSeconds = 0;
            return;
        }
        Choice c = chooseFrom(candidates, matchArtist, matchTitle, spotifyDurationSeconds);
        syncedLyrics = c.pick() == null ? List.of() : unstarred(c.pick().lines(), c.pick());
        if (c.pick() != null || !candidates.isEmpty()) {
            durationSeconds = c.pick() == null ? 0 : c.pick().durationSeconds();
        }
        versionMismatch = c.mismatch();
        mismatchSeconds = c.nearestSeconds();
        if (syncedLyrics.isEmpty() && !captionLines.isEmpty()
                && Math.abs(captionSeconds - spotifyDurationSeconds) <= SAME_VERSION_SECONDS) {
            syncedLyrics = captionLines;
            versionMismatch = false;
            mismatchSeconds = 0;
        }
        String logKey = lastTrackKey + "|" + Math.round(spotifyDurationSeconds) + "|" + candidates.size();
        if (!candidates.isEmpty() && !logKey.equals(lastChoiceLog)) {
            lastChoiceLog = logKey;
            SpotifyLyricsFeature.LOGGER.info("Lyrics versions for '{}' by '{}' (Spotify {} s): {}", lastTitle, lastArtist,
                    spotifyDurationSeconds > 0 ? Math.round(spotifyDurationSeconds * 10) / 10.0 : "unknown", c.why());
        }
    }

    /** {@link StarredWords#restore} from every listing of this song: the pick first, then the closest length. */
    private List<LyricLine> unstarred(List<LyricLine> lines, Candidate pick) {
        String want = titleKey(matchTitle);
        double seconds = spotifyDurationSeconds > 0 || pick == null ? spotifyDurationSeconds : pick.durationSeconds();
        List<Candidate> sources = new ArrayList<>(candidates.stream()
                .filter(c -> (want.isEmpty() || titleKey(c.title()).equals(want)) && artistListHas(c.artist(), matchArtist))
                .sorted(Comparator.comparingDouble(c -> Math.abs(c.durationSeconds() - seconds))).toList());
        if (pick != null) sources.add(0, pick);
        return StarredWords.restore(lines, sources,
                c -> Math.abs(c.durationSeconds() - seconds) <= SAME_VERSION_SECONDS);
    }

    /** This track's word-timed lines (Kugou), or null when none were found (yet). */
    private List<LyricLine> wordTimedLines = null;
    private boolean wordLookupTried = false;

    /** Word-timed lyrics per track, the last 64, misses included (an empty list). */
    private static final java.util.Map<String, List<LyricLine>> WORD_CACHE = new java.util.LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, List<LyricLine>> eldest) { return size() > 64; }
    };

    /** Once Spotify's length is known, asks Kugou once, off this thread, for word-timed lyrics. Caller holds the lock. */
    private void maybeLookUpWordTimed(String forTrackKey, String artist, String title) {
        if (wordLookupTried || !wantLyrics || spotifyDurationSeconds <= 0 || lastWasAd
                || !SpotifyHudConfig.getInstance().isWordTimedLyrics()) {
            return;
        }
        wordLookupTried = true;
        double seconds = spotifyDurationSeconds;
        LYRIC_FETCH.submit(() -> {
            List<LyricLine> found;
            boolean cached;
            synchronized (WORD_CACHE) {
                found = WORD_CACHE.get(forTrackKey);
            }
            cached = found != null;
            String why = "cached";
            if (found == null) {
                List<LyricLine> got = null;
                for (String t : titleSpellings(title)) {
                    if (got == null) {
                        got = KugouLyrics.fetch(artist, t, seconds);
                    }
                }
                why = KugouLyrics.lastResult();
                found = got == null ? List.of() : List.copyOf(got);
                if (!why.startsWith("failed") && !why.endsWith("failed")) {
                    synchronized (WORD_CACHE) {
                        WORD_CACHE.put(forTrackKey, found);   // a network failure is not cached
                    }
                }
            }
            synchronized (this) {
                if (!forTrackKey.equals(lastTrackKey)) return;
                if (!found.isEmpty()) {
                    wordTimedLines = found;
                    lyricsAnswered = true;
                    choose();
                    publish(snapshot.kind());
                }
                SpotifyLyricsFeature.LOGGER.info("Word times for '{}': {}", title, found.isEmpty()
                        ? "none from Kugou (" + why + "), lrclib's line times are used"
                        : "Kugou KRC, " + found.size() + " lines" + (cached ? " (cached)" : ", " + why));
            }
        });
    }

    /** The video's captions, shown while no database has lyrics for this track ({@link VideoCaptions}); empty when none. */
    private List<LyricLine> captionLines = List.of();
    /** The length {@link #captionLines} were matched at: a track whose length changes (an advert before a video) drops them. */
    private double captionSeconds = 0;
    /** The length captions were last asked for, 0 when not yet: one lookup per track and length, never one per poll. */
    private double captionsAskedSeconds = 0;
    private boolean captionsPending = false;

    /**
     * Once the lyric databases have answered with nothing for this track, asks {@link VideoCaptions} once, off this
     * thread and behind every lyric lookup, so lyrics that still arrive win. Caller holds the lock.
     */
    private void maybeLookUpCaptions(String forTrackKey) {
        double seconds = spotifyDurationSeconds;
        SpotifyHudConfig cfg = SpotifyHudConfig.getInstance();
        if (!lyricsAnswered || !syncedLyrics.isEmpty() || !wantLyrics || lastWasAd || seconds <= 0
                || Math.abs(seconds - captionsAskedSeconds) <= SAME_VERSION_SECONDS
                || !cfg.isHudEnabled() || !cfg.isVideoCaptions()) {
            return;
        }
        maybeLookUpByLength(forTrackKey, matchArtist, matchTitle);   // the last lyric lookup, queued first
        captionsAskedSeconds = seconds;
        captionsPending = true;
        String channel = lastArtist;
        String title = lastTitle;
        LYRIC_FETCH.submit(() -> {
            List<LyricLine> found = List.of();
            try {
                boolean ask;
                synchronized (this) {
                    ask = forTrackKey.equals(lastTrackKey) && seconds == captionsAskedSeconds && syncedLyrics.isEmpty();
                }
                if (ask) {
                    found = VideoCaptions.find(channel, title, seconds);
                }
            } finally {
                synchronized (this) {
                    if (forTrackKey.equals(lastTrackKey) && seconds == captionsAskedSeconds) {
                        captionsPending = false;
                        captionLines = found;
                        captionSeconds = seconds;
                        choose();
                        publish(snapshot.kind());
                    }
                }
            }
        });
    }

    /** The last choice logged, so a re-choose with nothing new does not log again. */
    private String lastChoiceLog = "";

    /**
     * Which lrclib listing to use, and why.
     *
     * @param pick          the listing whose lines are used, or null for none
     * @param mismatch       no listing is Spotify's length: the HUD says the lyrics are for another version
     * @param nearestSeconds the length of the nearest listing (for that note), 0 when none
     * @param why            every candidate considered and the reason the pick won, for the log
     */
    record Choice(Candidate pick, boolean mismatch, double nearestSeconds, String why) {
    }

    /**
     * Scores every candidate. The SAME SONG has an equal {@link #titleKey} and an artist credit naming Spotify's artist;
     * one within {@link #SAME_VERSION_SECONDS} of Spotify's length is the same RECORDING (closest wins). With none that
     * close the closest same-song listing is used with the other-version note; with no same-song listing, nothing.
     * Without Spotify's length the best name match is used.
     */
    static Choice chooseFrom(List<Candidate> candidates, String artist, String title, double spotifySeconds) {
        if (candidates.isEmpty()) return new Choice(null, false, 0, "no listings with synced lyrics");
        String want = titleKey(title);
        StringBuilder why = new StringBuilder();
        Candidate bestSame = null;
        double bestSameDiff = Double.MAX_VALUE;
        Candidate closest = null;
        double closestDiff = Double.MAX_VALUE;
        double nearestAny = 0;
        double nearestAnyDiff = Double.MAX_VALUE;
        Candidate byName = null;
        List<Candidate> same = new ArrayList<>();
        int n = 0;
        for (Candidate c : candidates) {
            boolean titleOk = want.isEmpty() || titleKey(c.title()).equals(want);
            boolean artistOk = artistListHas(c.artist(), artist);
            double diff = spotifySeconds > 0 && c.durationSeconds() > 0 ? Math.abs(c.durationSeconds() - spotifySeconds)
                    : Double.MAX_VALUE;
            if (n++ < 12) {
                why.append(n == 1 ? "" : "; ").append('\'').append(c.title()).append("' / '").append(c.artist())
                        .append("' ").append(c.durationSeconds()).append(" s")
                        .append(titleOk ? "" : " (other title)").append(artistOk ? "" : " (other artist)");
            }
            if (diff < nearestAnyDiff) {
                nearestAnyDiff = diff;
                nearestAny = c.durationSeconds();
            }
            if (!titleOk || !artistOk) continue;
            if (byName == null) {
                byName = c;
            }
            if (diff <= SAME_VERSION_SECONDS) {
                same.add(c);
                if (diff < bestSameDiff) {
                    bestSameDiff = diff;
                    bestSame = c;
                }
            }
            if (diff < closestDiff) {
                closestDiff = diff;
                closest = c;
            }
        }
        if (candidates.size() > 12) {
            why.append("; and ").append(candidates.size() - 12).append(" more");
        }
        if (spotifySeconds <= 0) {
            Candidate pick = byName != null ? byName : candidates.get(0);
            return new Choice(pick, false, 0, why + " -> '" + pick.title() + "' " + pick.durationSeconds()
                    + " s: the best name match (Spotify's length not known)");
        }
        Candidate consensus = consensus(same, spotifySeconds);
        if (consensus != null && consensus != bestSame) {
            return new Choice(consensus, false, 0, why + " -> '" + consensus.title() + "' " + consensus.durationSeconds()
                    + " s: same song; its line times agree best with the other " + (same.size() - 1)
                    + " listings of this length (the closest length, " + bestSame.durationSeconds() + " s, does not)");
        }
        if (bestSame != null) {
            return new Choice(bestSame, false, 0, why + " -> '" + bestSame.title() + "' " + bestSame.durationSeconds()
                    + " s: same song, " + Math.round(bestSameDiff * 10) / 10.0 + " s from Spotify's length");
        }
        if (closest != null && closestDiff != Double.MAX_VALUE) {
            return new Choice(closest, true, closest.durationSeconds(), why + " -> '" + closest.title() + "' "
                    + closest.durationSeconds() + " s: same song but no listing within " + SAME_VERSION_SECONDS
                    + " s; the closest is used and the HUD says it is another version");
        }
        return new Choice(null, true, nearestAny, why + " -> none: no listing is this song by this artist");
    }

    /**
     * Among three or more listings of the same recording, the one whose line times sit closest to the others' (smallest
     * median distance to each other listing's nearest line), or null with fewer. A tie within 50 ms keeps the closer length.
     */
    static Candidate consensus(List<Candidate> same, double spotifySeconds) {
        if (same.size() < 3) return null;
        same.sort(Comparator.comparingDouble(c -> Math.abs(c.durationSeconds() - spotifySeconds)));
        Candidate best = null;
        double bestScore = Double.MAX_VALUE;
        double[] perOther = new double[same.size() - 1];
        for (Candidate c : same) {
            int k = 0;
            for (Candidate o : same) {
                if (o != c) perOther[k++] = medianGap(c.lines(), o.lines());
            }
            double score = median(perOther);
            if (score < bestScore - 0.05) {
                bestScore = score;
                best = c;
            }
        }
        return best;
    }

    /**
     * Kugou's word-timed lines moved by their median offset onto lrclib's chosen lines, when at least five lines pair up
     * within 1.5 s: Kugou keeps the words, lrclib keeps the clock (Kugou's ran late against the vocals).
     */
    static List<LyricLine> onto(List<LyricLine> words, List<LyricLine> lines) {
        if (words.isEmpty() || lines.isEmpty()) return words;
        double[] d = new double[words.size()];
        int n = 0;
        for (LyricLine w : words) {
            double t = w.timeSeconds();
            double best = Double.MAX_VALUE;
            for (LyricLine l : lines) {
                double g = t - l.timeSeconds();
                if (Math.abs(g) < Math.abs(best)) best = g;
            }
            if (Math.abs(best) < 1.5) d[n++] = best;
        }
        if (n < 5) return words;
        double off = median(java.util.Arrays.copyOf(d, n));
        if (Math.abs(off) < 0.03) return words;
        List<LyricLine> out = new ArrayList<>(words.size());
        for (LyricLine w : words) {
            LyricTiming.Parsed p = w.parsed();
            double[] st = p.wordStarts().clone();
            for (int i = 0; i < st.length; i++) {
                st[i] -= off;
            }
            out.add(new LyricLine(w.timeSeconds() - off, w.text(), new LyricTiming.Parsed(p.text(), p.words(), st, p.weights())));
        }
        return List.copyOf(out);
    }

    /** Median over a's lines of the distance to b's nearest line, in seconds (b sorted by time). */
    private static double medianGap(List<LyricLine> a, List<LyricLine> b) {
        if (a.isEmpty() || b.isEmpty()) return Double.MAX_VALUE;
        double[] gaps = new double[a.size()];
        for (int i = 0; i < gaps.length; i++) {
            double t = a.get(i).timeSeconds();
            int lo = 0;
            int hi = b.size() - 1;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (b.get(mid).timeSeconds() < t) lo = mid + 1;
                else hi = mid;
            }
            double g = Math.abs(b.get(lo).timeSeconds() - t);
            if (lo > 0) g = Math.min(g, t - b.get(lo - 1).timeSeconds());
            gaps[i] = g;
        }
        return median(gaps);
    }

    private static double median(double[] v) {
        double[] s = v.clone();
        java.util.Arrays.sort(s);
        return s[s.length / 2];
    }

    /** The title as Spotify gives it, and with a trailing " - X" written as " (X)" when it has one. */
    static List<String> titleSpellings(String title) {
        int dash = title == null ? -1 : title.lastIndexOf(" - ");
        if (dash <= 0 || dash + 3 >= title.length()) return title == null ? List.of() : List.of(title);
        return List.of(title, title.substring(0, dash) + " (" + title.substring(dash + 3).trim() + ")");
    }

    /** The current track's album from Windows' media session, or "" (set by {@link #poll}). */
    private volatile String lastAlbum = "";

    /** The first candidate that is the same recording as Spotify's, or null (see {@link #chooseFrom}). */
    static Candidate pickVersion(List<Candidate> candidates, String artist, String title, double spotifySeconds) {
        Choice c = chooseFrom(candidates, artist, title, spotifySeconds);
        return c.mismatch() ? null : c.pick();
    }

    private static final Pattern FEAT = Pattern.compile(
            "[(\\[]\\s*(?:feat\\.?|ft\\.?|featuring|with)\\s[^)\\]]{0,120}[)\\]]|\\s-\\s*(?:feat\\.?|ft\\.?|featuring)\\s.{0,120}$"
                    + "|\\s(?:feat\\.?|ft\\.?|featuring)\\s.{0,120}$");
    /** Tags that name the same recording (remaster, explicit or clean label, year), dropped before comparing. */
    private static final Pattern SAME_RECORDING_TAG = Pattern.compile(
            "\\b(?:\\d{4}\\s+)?(?:digital(?:ly)?\\s+)?remaster(?:ed)?(?:\\s+(?:version|edition))?(?:\\s+\\d{4})?\\b"
                    + "|\\b(?:explicit|clean)(?:\\s+version)?\\b|\\balbum version\\b|\\bmono\\b|\\bstereo\\b");

    /**
     * A title reduced to what tells songs apart: lower case, feat. and same-recording tags dropped, only letters and
     * digits kept. "Song - Remastered 2011" equals "Song"; "Song - X Remix" equals "Song (X Remix)" but not "Song".
     */
    static String titleKey(String title) {
        if (title == null) return "";
        String lower = title.toLowerCase(java.util.Locale.ROOT);
        String key = words(SAME_RECORDING_TAG.matcher(FEAT.matcher(lower).replaceAll(" ")).replaceAll(" "));
        return key.isEmpty() ? words(lower) : key;   // a song CALLED "Clean" keeps its name
    }

    static String words(String t) {
        StringBuilder b = new StringBuilder(t.length());
        boolean space = true;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
                b.append(ch);
                space = false;
            } else if (!space) {
                b.append(' ');
                space = true;
            }
        }
        return b.toString().trim();
    }

    /** Whether lrclib's artist credit ("A, B", "A & B", "A feat. B") names every artist Spotify gave. */
    static boolean artistListHas(String listed, String want) {
        if (want == null || want.isBlank()) return true;
        if (listed == null) return false;
        java.util.Set<String> have = splitArtists(listed);
        for (String a : splitArtists(want)) {
            if (!have.contains(a)) return false;
        }
        return true;
    }

    private static java.util.Set<String> splitArtists(String credit) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String part : credit.toLowerCase(java.util.Locale.ROOT)
                .split("\\s*(?:,|\u3001|&|;|/|\\bfeat\\.?|\\bft\\.?|\\bfeaturing\\b|\\bwith\\b|\\sx\\s|\\band\\b)\\s*")) {
            String p = part.trim();
            if (!p.isEmpty()) {
                out.add(p);
            }
        }
        return out;
    }

    /** What the last poll saw, for Song Tag ({@link SongShare}); null before the first poll or once polling stops. */
    private volatile NowPlaying lastNowPlaying = null;
    /** False while only Song Tag polls: lrclib is not asked for lyrics then. */
    private volatile boolean wantLyrics = true;
    /** The track lyrics were last requested for, so turning lyrics on mid-song still fetches them. */
    private String lyricsRequestedFor = null;

    /**
     * Never throws; a failed poll keeps the last lyric. {@code fullLyricsMode} only picks the wording of the track-change
     * announcement ({@link #isCurrentLyricTransition()} tells callers one is showing).
     */
    public synchronized void poll(SpotifyDesktopSource source, SpotifyMediaSession session, boolean fullLyricsMode) {
        if (source == null) return;
        try {
            NowPlaying nowPlaying = source.fetch();
            long now = System.currentTimeMillis();
            lastAlbum = session == null ? "" : session.album();
            SpotifyMediaSession.Timeline timeline = session == null ? null : session.latest(now);
            if (timeline != null && !session.fromSpotify()) {
                // Another player (web Spotify, Apple Music...) is what plays: its title and artist are the track, and a
                // length of 0 means it reports no clock, so its position is not believed.
                if (nowPlaying.kind() != NowPlaying.Kind.TRACK && nowPlaying.kind() != NowPlaying.Kind.AD) {
                    nowPlaying = otherPlayer(timeline);
                }
                if (timeline.endMs() <= 0) {
                    timeline = null;
                }
            }
            pollAt(nowPlaying, timeline, now, fullLyricsMode);
        } catch (Exception e) {
            SpotifyLyricsFeature.LOGGER.warn("Poll failed: {}", String.valueOf(e), e);
        }
    }

    /** What another player's reading says is playing: its track while it plays, paused otherwise. */
    static NowPlaying otherPlayer(SpotifyMediaSession.Timeline t) {
        if (t.playing() && !t.title().isBlank()) return NowPlaying.track(t.artist(), t.title());
        return NowPlaying.paused();
    }

    /** One poll with what the window title and the media session said at wall time {@code now}; the testkit calls it directly. */
    public synchronized void pollAt(NowPlaying nowPlaying, SpotifyMediaSession.Timeline timeline, long now,
                                    boolean fullLyricsMode) {
        {
            // A playing reading of this track taken after the clock stopped is the resume, before the title says so.
            // Not on the poll that first sees the title paused with the clock running: that reading predates the pause.
            boolean titleWasPaused = titlePaused;
            titlePaused = nowPlaying.kind() == NowPlaying.Kind.PAUSED;
            if (titlePaused && timeline != null && timeline.playing() && lastTrackKey != null
                    && !lastWasAd && timeline.updatedMs() > pausedAtMs && (titleWasPaused || !clock.running())
                    && timeline.matches(lastArtist, lastTitle)) {
                nowPlaying = NowPlaying.track(lastArtist, lastTitle);
            }
            lastNowPlaying = nowPlaying;
            if (timeline != null) {
                lastSeenUpdatedMs = timeline.updatedMs();
            }

            if (nowPlaying.kind() == NowPlaying.Kind.PAUSED) {
                // The track is remembered, or a resume would announce it as a new track.
                if (clock.running()) {
                    resyncPending = true;   // Spotify's reading of the pause is exact: take the next one as it is
                    pausedAtMs = now;
                }
                clock.pause(now);
                // A scrub while paused: the paused position is believed.
                if (timeline != null && !lastWasAd && timeline.paused() && timeline.matches(lastArtist, lastTitle)
                        && timeline.updatedMs() >= lastEventMs - EVENT_SLACK_MS) {
                    follow(timeline, now);
                }
                currentLyric = "";
                currentIsTransition = false;
                publish(NowPlaying.Kind.PAUSED);
                return;
            }

            String trackKey = nowPlaying.key();
            boolean isAd = nowPlaying.kind() == NowPlaying.Kind.AD;
            String title = isAd ? AD_TITLE : nowPlaying.title();

            if (!trackKey.equals(lastTrackKey)) {
                boolean firstTrack = lastTrackKey == null;
                if (lastTrackKey != null) {
                    currentLyric = fullLyricsMode
                            ? "And that was " + lastTrackTitle + ", now playing " + title
                            : "I just finished listening to " + lastTrackTitle
                              + ", now I'm listening to " + title;
                    currentIsTransition = true;
                    transitionMessageUntilMs = now + 5000;
                } else if (isAd) {
                    currentLyric = "Now I'm listening to " + AD_TITLE;
                    currentIsTransition = true;
                    transitionMessageUntilMs = now + 5000;
                }
                lastTrackKey = trackKey;
                lastTrackTitle = title;
                lastArtist = isAd ? "" : nowPlaying.artist();
                lastTitle = isAd ? "" : nowPlaying.title();
                String[] names = lookupNames(lastArtist, lastTitle);
                matchArtist = names[0];
                matchTitle = names[1];
                lastWasAd = isAd;
                durationSeconds = 0;
                spotifyDurationSeconds = 0;
                lyricsAnswered = isAd;
                candidates = List.of();
                versionMismatch = false;
                mismatchSeconds = 0;
                durationLookupTried = false;
                wordTimedLines = null;
                wordLookupTried = false;
                captionLines = List.of();
                captionSeconds = 0;
                captionsAskedSeconds = 0;
                captionsPending = false;
                positionFromSpotify = false;
                // The session's first track may have played for minutes, so any reading is believed; after a change only a newer one.
                lastEventMs = firstTrack ? 0 : now;
                clock.start(now);
                syncedLyrics = List.of();
                lyricsRequestedFor = null;
                SpotifyLyricsFeature.LOGGER.info("Now playing: artist='{}' title='{}'",
                        nowPlaying.artist(), title);
            } else if (!clock.running() && (titleWasPaused || timeline == null || !timeline.paused()
                    || timeline.updatedMs() < lastEventMs || !timeline.matches(nowPlaying.artist(), nowPlaying.title()))) {
                // Resumed after a pause, same track. Not while the title said playing all along and the reading says paused.
                clock.resume(now);
                lastEventMs = now;
                resyncPending = true;   // the resume was seen up to a poll late: Spotify's reading of it fixes that
            }
            // Fetched off this thread (an HTTP round trip), once per track, only while lyrics are wanted.
            if (!isAd && wantLyrics && !trackKey.equals(lyricsRequestedFor)) {
                lyricsRequestedFor = trackKey;
                requestLyrics(trackKey, matchArtist, matchTitle);
            }

            // Spotify's own clock when Windows reports it: length, a pause the title has not shown, and its position.
            boolean pausedBySession = false;
            if (!isAd && timeline != null && timeline.matches(nowPlaying.artist(), nowPlaying.title())) {
                double length = timeline.endMs() > 0 ? timeline.endMs() / 1000.0 : 0;
                if (length > 0 && Math.abs(length - spotifyDurationSeconds) > 0.01) {
                    spotifyDurationSeconds = length;
                    choose();
                }
                // A paused reading older than the resume this engine saw is from before it.
                if (timeline.paused() && timeline.updatedMs() >= lastEventMs) {
                    if (clock.running()) {
                        resyncPending = true;
                        pausedAtMs = now;
                    }
                    clock.pause(now);
                    pausedBySession = true;
                    if (timeline.updatedMs() >= lastEventMs - EVENT_SLACK_MS) {
                        follow(timeline, now);
                    }
                } else if (timeline.playing() && timeline.updatedMs() >= lastEventMs - EVENT_SLACK_MS) {
                    follow(timeline, now);
                }
                maybeLookUpWordTimed(trackKey, matchArtist, matchTitle);
                maybeLookUpByLength(trackKey, matchArtist, matchTitle);
                maybeLookUpCaptions(trackKey);
            }
            if (pausedBySession) {
                currentLyric = "";
                currentIsTransition = false;
                publish(NowPlaying.Kind.PAUSED);
                return;
            }

            if (transitionMessageUntilMs != 0 && now >= transitionMessageUntilMs) {
                transitionMessageUntilMs = 0;
                currentLyric = "";
                currentIsTransition = false;
            }

            // Not while a transition message shows, or it would be overwritten by the new track's first line.
            // A video's captions are shown, never sent to chat.
            if (transitionMessageUntilMs == 0 && !syncedLyrics.isEmpty() && syncedLyrics != captionLines) {
                double elapsed = clock.elapsedMs(now) / 1000.0 + SEND_LEAD_SECONDS;
                currentLyric = currentLyricAt(elapsed);
                currentIsTransition = false;
            }
            publish(nowPlaying.kind());
        }
    }

    /** What the title portion says while an advert plays. */
    private static final String AD_TITLE = "an ad";

    /** How far ahead of a line's timestamp it is sent, to cover the round trip to Hypixel; small, as early reads worse than late. */
    private static final double SEND_LEAD_SECONDS = 0.25;

    /** Lyrics are fetched off the poll thread. */
    private static final java.util.concurrent.ExecutorService LYRIC_FETCH =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "killer560smod-spotify-lyrics-fetch");
                t.setDaemon(true);
                return t;
            });

    /** Looks the lyrics up in the background; installed only if it is still the current track (skips fire several requests). */
    private void requestLyrics(String forTrackKey, String artist, String title) {
        LYRIC_FETCH.submit(() -> {
            Fetched fetched;
            synchronized (FETCH_CACHE) {
                fetched = FETCH_CACHE.get(forTrackKey);
            }
            if (fetched == null) {
                fetched = lookUp(forTrackKey, artist, title);
                if (!fetched.candidates().isEmpty() || fetched == Fetched.MISS) {
                    synchronized (FETCH_CACHE) {
                        FETCH_CACHE.put(forTrackKey, fetched);
                    }
                }
            }
            final Fetched result = fetched;
            synchronized (this) {
                if (forTrackKey.equals(lastTrackKey)) {
                    candidates = result.candidates();
                    durationSeconds = result.durationSeconds();
                    lyricsAnswered = true;
                    choose();
                    maybeLookUpCaptions(forTrackKey);   // asked here so the HUD shows no "none" between the two lookups
                    publish(snapshot.kind());
                    int timed = 0;
                    for (LyricLine l : syncedLyrics) {
                        if (l.parsed().timed()) {
                            timed++;
                        }
                    }
                    SpotifyLyricsFeature.LOGGER.info("Lyrics for '{}': {} version(s) with synced lines, using {} line(s){}, {}",
                            title, candidates.size(), syncedLyrics.size(), versionMismatch ? " (none is Spotify's length)" : "",
                            syncedLyrics.isEmpty() ? "no words" : timed == 0
                                    ? "line times only (the lit word is an estimate within each line)"
                                    : timed + " line(s) with real word times");
                }
            }
        });
    }

    /** When the search found no version of Spotify's length, asks lrclib once for that exact length (the search returns only 20). Caller holds the lock. */
    private void maybeLookUpByLength(String forTrackKey, String artist, String title) {
        if (durationLookupTried || !lyricsAnswered || spotifyDurationSeconds <= 0
                || pickVersion(candidates, artist, title, spotifyDurationSeconds) != null) {
            return;
        }
        durationLookupTried = true;
        long seconds = Math.round(spotifyDurationSeconds);
        String album = lastAlbum;
        LYRIC_FETCH.submit(() -> {
            // Both title spellings are tried; the album only when Windows gave one.
            Candidate found = null;
            for (String t : titleSpellings(title)) {
                if (found == null && !album.isBlank()) {
                    found = fetchByLength(artist, t, album, seconds);
                }
                if (found == null) {
                    found = fetchByLength(artist, t, "", seconds);
                }
            }
            synchronized (this) {
                if (found != null && forTrackKey.equals(lastTrackKey)) {
                    List<Candidate> more = new ArrayList<>(candidates);
                    more.add(found);
                    candidates = List.copyOf(more);
                    choose();
                    publish(snapshot.kind());
                    SpotifyLyricsFeature.LOGGER.info("Lyrics for '{}' at {} s: {}", title, seconds,
                            versionMismatch ? "still not Spotify's version" : "found Spotify's version");
                }
            }
        });
    }

    /**
     * Keeps the clock on Spotify's own position (caller holds the lock): the reading's position at its own
     * {@code updatedMs} carried forward to {@code now}. The clock is set to it on the first reading of a track, on a
     * disagreement over {@link PlaybackClock#JUMP_MS}, and on the first new reading after a pause or resume; for drift only
     * when the median of the last three new readings is over {@link PlaybackClock#DRIFT_MS} off, eased in by at most
     * {@link #SLEW_MS} a poll. A correction over {@value #LOG_DRIFT_MS} ms is logged. After a seek from {@link #nudge} an
     * older reading is not believed.
     */
    private void follow(SpotifyMediaSession.Timeline timeline, long now) {
        if (now < nudgeUntilMs && timeline.updatedMs() <= nudgeBeforeUpdatedMs) {
            return;   // taken before the seek we just asked for
        }
        long before = clock.elapsedMs(now);
        long real = timeline.positionAt(now);
        long diff = real - before;
        boolean fresh = timeline.updatedMs() != lastSyncUpdatedMs;
        boolean newer = timeline.updatedMs() > lastSyncUpdatedMs;
        boolean first = !positionFromSpotify;
        boolean jump = first || Math.abs(diff) > PlaybackClock.JUMP_MS;
        if (fresh) {
            lastSyncUpdatedMs = timeline.updatedMs();
        }
        if (jump || (newer && resyncPending)) {
            // A new track, a seek, or a pause or resume reading is exact: set the clock and restart the drift history.
            // After a new track or seek the next reading is taken exactly too (Spotify sends one when the sound starts).
            clock.set(real, now);
            resyncPending = jump;
            recentCount = 0;
            slewLeftMs = 0;
            corrections++;
            lastCorrectionMs = diff;
            if (Math.abs(diff) > LOG_DRIFT_MS) {
                String why = first ? "first reading of the track" : Math.abs(diff) > PlaybackClock.JUMP_MS
                        ? "seek" : "pause or resume seen late";
                SpotifyLyricsFeature.LOGGER.info("Spotify lyric clock corrected by {} ms ({}): {} -> {}",
                        (diff > 0 ? "+" : "") + diff, why, mmss(before), mmss(real));
            }
        } else {
            if (fresh) {
                // Drift: only when the median of the last three new readings is off by more than DRIFT_MS, eased in.
                noteOffset(diff, now);
                recent[recentCount % recent.length] = diff;
                recentCount++;
                long med = median();
                if (recentCount >= 2 && Math.abs(med) > SNAP_MS) {
                    // Two readings agree the clock is this far off: set it now, easing would show the wrong line.
                    clock.set(clock.elapsedMs(now) + med, now);
                    recentCount = 0;
                    slewLeftMs = 0;
                    corrections++;
                    lastCorrectionMs = med;
                    SpotifyLyricsFeature.LOGGER.info("Spotify lyric clock set {} ms onto Spotify (drift)",
                            (med > 0 ? "+" : "") + med);
                } else if (recentCount >= 2 && Math.abs(med) > PlaybackClock.DRIFT_MS) {
                    slewLeftMs = med;
                    driftTotalMs = med;
                }
            }
            if (slewLeftMs != 0 && clock.running()) {
                long step = Math.max(-SLEW_MS, Math.min(SLEW_MS, slewLeftMs));
                clock.set(clock.elapsedMs(now) + step, now);
                slewLeftMs -= step;
                for (int i = 0; i < recent.length; i++) {
                    recent[i] -= step;   // the stored offsets were measured against the clock before this step
                }
                if (slewLeftMs == 0) {
                    corrections++;
                    lastCorrectionMs = driftTotalMs;
                    if (Math.abs(driftTotalMs) > LOG_DRIFT_MS) {
                        SpotifyLyricsFeature.LOGGER.info("Spotify lyric clock eased {} ms back onto Spotify (drift)",
                                (driftTotalMs > 0 ? "+" : "") + driftTotalMs);
                    }
                }
            }
        }
        positionFromSpotify = true;
    }

    /** Drift is eased in by at most this much a poll. */
    static final long SLEW_MS = 30;
    /** Drift two readings agree on above this is set at once, not eased. */
    static final long SNAP_MS = 250;
    /** A pause, resume or track start was just seen: the next new reading is taken exactly, not filtered. */
    private boolean resyncPending;
    private final long[] recent = new long[3];
    private int recentCount;
    private long slewLeftMs;
    private long driftTotalMs;

    private long median() {
        int n = Math.min(recentCount, recent.length);
        if (n == 0) return 0;
        long a = recent[0];
        long b = n > 1 ? recent[1] : a;
        long c = n > 2 ? recent[2] : b;
        return Math.max(Math.min(a, b), Math.min(Math.max(a, b), c));
    }

    private long checkSinceMs;
    private int checkReadings;
    private long checkMaxAbs;
    private long checkSumAbs;

    /** Gathers each new reading's disagreement with the clock; once a minute, if any was over 40 ms, logs one line. */
    private void noteOffset(long diff, long now) {
        if (checkSinceMs == 0) {
            checkSinceMs = now;
        }
        checkReadings++;
        checkMaxAbs = Math.max(checkMaxAbs, Math.abs(diff));
        checkSumAbs += Math.abs(diff);
        if (now - checkSinceMs >= 60_000) {
            if (checkMaxAbs > 40) {
                SpotifyLyricsFeature.LOGGER.info("Spotify clock check: {} reading(s) in {} s, off by {} ms on average, {} ms at most",
                        checkReadings, (now - checkSinceMs) / 1000, checkSumAbs / Math.max(1, checkReadings), checkMaxAbs);
            }
            checkSinceMs = now;
            checkReadings = 0;
            checkMaxAbs = 0;
            checkSumAbs = 0;
        }
    }

    /** Corrections at least this big are logged. */
    static final long LOG_DRIFT_MS = 300;
    /** How long after a {@link #nudge} readings from before it are ignored. */
    private static final long NUDGE_HOLD_MS = 2000;

    private long lastSyncUpdatedMs = Long.MIN_VALUE;
    private long lastSeenUpdatedMs = Long.MIN_VALUE;
    private long nudgeBeforeUpdatedMs = Long.MIN_VALUE;
    private long nudgeUntilMs = 0;
    private volatile long corrections;
    private volatile long lastCorrectionMs;

    /**
     * Moves the clock by {@code deltaMs} at once for a Rewind or Skip Ahead just sent to Spotify; its own reading of the
     * seek then corrects it. Readings taken before the press are ignored for {@value #NUDGE_HOLD_MS} ms.
     */
    public synchronized void nudge(long deltaMs, long now) {
        if (lastTrackKey == null || lastWasAd) return;
        long target = Math.max(0, clock.elapsedMs(now) + deltaMs);
        if (spotifyDurationSeconds > 0) {
            target = Math.min(target, Math.max(0, (long) (spotifyDurationSeconds * 1000) - 1000));
        }
        clock.set(target, now);
        nudgeBeforeUpdatedMs = lastSeenUpdatedMs;
        nudgeUntilMs = now + NUDGE_HOLD_MS;
        publish(snapshot.kind());
    }

    private static String mmss(long ms) {
        long s = Math.max(0, ms / 1000);
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    /** How much older than the last track change or resume a reading may be and still be believed (the title is polled). */
    private static final long EVENT_SLACK_MS = 1000;

    /** lrclib's answers per track, the last 64, so a replay asks nothing. A failed lookup is not cached. */
    private static final java.util.Map<String, Fetched> FETCH_CACHE = new java.util.LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, Fetched> eldest) { return size() > 64; }
    };

    /** What lrclib gave for one track: every version with synced lines, and the first listing's length (0 = unknown). */
    private record Fetched(List<Candidate> candidates, double durationSeconds) {
        static final Fetched NOTHING = new Fetched(List.of(), 0);
        /** No answer at all (refused, timed out). */
        static final Fetched UNREACHABLE = new Fetched(List.of(), 0);
        /** Every search was answered and none had synced lyrics: cached. */
        static final Fetched MISS = new Fetched(List.of(), 0);
    }

    public NowPlaying lastNowPlaying() { return lastNowPlaying; }

    /** Polling stopped: what was playing is no longer known. */
    public void forgetNowPlaying() { lastNowPlaying = null; }

    public void setFetchLyrics(boolean fetch) { wantLyrics = fetch; }

    public synchronized String getCurrentLyric() { return currentLyric; }

    /** Whether {@link #getCurrentLyric()} is a track-change announcement rather than a lyric line. */
    public synchronized boolean isCurrentLyricTransition() { return currentIsTransition; }

    private String currentLyricAt(double elapsedSeconds) {
        String current = "";
        for (LyricLine line : syncedLyrics) {
            if (line.timeSeconds() <= elapsedSeconds) current = line.text();
            else break;
        }
        return current;
    }

    /**
     * lrclib by artist and title, then (while nothing of this song is found) by title alone and by free text. A busy
     * answer (429, 5xx) is asked again after 1 s and 3 s while the track still plays; no answer ends the lookup.
     */
    private Fetched lookUp(String forTrackKey, String artist, String title) {
        List<Candidate> all = new ArrayList<>();
        double duration = 0;
        boolean unreachable = false;
        String[] queries = {
                "?artist_name=" + urlEncode(artist) + "&track_name=" + urlEncode(title),
                "?track_name=" + urlEncode(title),
                "?q=" + urlEncode(artist + " " + title)};
        for (String q : queries) {
            Fetched f = null;
            for (int attempt = 0; f == null && attempt < 3; attempt++) {
                if (attempt > 0 && !waitWhileCurrent(forTrackKey, attempt == 1 ? 1000 : 3000)) return Fetched.NOTHING;
                f = fetchLyrics(LRCLIB_URL + q, artist, title);
            }
            if (f == Fetched.UNREACHABLE) {
                unreachable = true;
                break;
            }
            if (f == null) continue;
            if (duration == 0) duration = f.durationSeconds();
            for (Candidate c : f.candidates()) {
                if (!all.contains(c)) all.add(c);
            }
            if (hasSong(all, artist, title)) break;
        }
        return !all.isEmpty() ? new Fetched(List.copyOf(all), duration) : unreachable ? Fetched.NOTHING : Fetched.MISS;
    }

    /** Whether any listing is this song (title and artist; the length is judged later, once Spotify's is known). */
    static boolean hasSong(List<Candidate> listings, String artist, String title) {
        String want = titleKey(title);
        for (Candidate c : listings) {
            if (titleKey(c.title()).equals(want) && artistListHas(c.artist(), artist)) return true;
        }
        return false;
    }

    private boolean waitWhileCurrent(String forTrackKey, long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        synchronized (this) {
            return forTrackKey.equals(lastTrackKey);
        }
    }

    /** Noise a video adds to a title: "(Official Music Video)", "[HD]", "| Label". */
    private static final Pattern VIDEO_NOISE = Pattern.compile(
            "(?i)\\s*[(\\[][^)\\]]{0,40}?\\b(?:official|video|audio|lyrics?|visuali[sz]er|hd|hq|4k|mv|m/v)\\b[^)\\]]{0,40}[)\\]]"
                    + "|\\s+\\|.{0,120}$");
    /** A trailing "ft. X" or bare "Lyric Video" / "Official Audio" tag without brackets. */
    private static final Pattern VIDEO_TAIL = Pattern.compile(
            "(?i)\\s+(?:(?:ft|feat)\\.?\\s.*|(?:official\\s+)?(?:lyrics?|music|audio)\\s+video|official\\s+(?:audio|video))$");
    /** A channel name around an artist's: "Artist - Topic", "ArtistVEVO". */
    static final Pattern CHANNEL = Pattern.compile("(?i)\\s*-\\s*topic$|vevo$|\\s+official$");

    /** The artist and title to look lyrics up by: a music app's as they are, a video's cleaned of noise and split at "Artist - Song". */
    static String[] lookupNames(String artist, String title) {
        if (artist == null || title == null) return new String[] {artist == null ? "" : artist, title == null ? "" : title};
        String a = CHANNEL.matcher(artist).replaceAll("").trim();
        String t = VIDEO_NOISE.matcher(title).replaceAll("").trim();
        t = VIDEO_TAIL.matcher(t).replaceAll("").trim();
        boolean video = !t.equals(title) || !a.equals(artist);
        int dash = t.indexOf(" - ");
        if (dash > 0 && dash + 3 < t.length()) {
            String left = t.substring(0, dash).trim();
            String compactLeft = left.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
            String compactArtist = a.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
            if (video || (!compactLeft.isEmpty() && compactLeft.equals(compactArtist))) {
                return new String[] {left, t.substring(dash + 3).trim()};
            }
        }
        return new String[] {a.isEmpty() ? artist : a, t.isEmpty() ? title : t};
    }

    /** Test hook: answers an lrclib search instead of the network (null answer = HTTP 429). */
    static volatile java.util.function.Function<String, String> testLrclib;

    /** One lrclib search; null when it should be asked again (busy, server error), UNREACHABLE with no answer. */
    private Fetched fetchLyrics(String url, String artist, String title) {
        try {
            java.util.function.Function<String, String> fake = testLrclib;
            int status;
            String body;
            if (fake != null) {
                body = fake.apply(url);
                status = body == null ? 429 : 200;
            } else {
                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                        .timeout(java.time.Duration.ofSeconds(10)).GET().build();
                HttpResponse<String> response = ModNet.send(http, request, HttpResponse.BodyHandlers.ofString());
                status = response.statusCode();
                body = response.body();
            }
            if (status / 100 != 2) {
                SpotifyLyricsFeature.LOGGER.warn("lrclib search failed: HTTP {} for artist='{}' title='{}'", status, artist, title);
                return status == 429 || status >= 500 ? null : Fetched.NOTHING;
            }

            JsonArray results = JsonParser.parseString(body).getAsJsonArray();
            if (results.isEmpty()) {
                SpotifyLyricsFeature.LOGGER.info("lrclib had no results at all for artist='{}' title='{}'", artist, title);
                return Fetched.NOTHING;
            }

            // The search is fuzzy (remixes, covers). Every listing with synced lyrics is kept, exact matches first,
            // so choose() can pick by Spotify's length.
            List<Candidate> exact = new ArrayList<>();
            List<Candidate> rest = new ArrayList<>();
            for (JsonElement el : results) {
                JsonObject obj = el.getAsJsonObject();
                Candidate c = candidate(obj);
                if (c == null) continue;
                (same(obj, "trackName", title) && same(obj, "artistName", artist) ? exact : rest).add(c);
            }
            exact.addAll(rest);
            double duration = exact.isEmpty() ? duration(results.get(0).getAsJsonObject()) : exact.get(0).durationSeconds();
            if (exact.isEmpty()) {
                SpotifyLyricsFeature.LOGGER.info(
                        "lrclib had {} result(s) for artist='{}' title='{}' but none had synced lyrics",
                        results.size(), artist, title);
            }
            return new Fetched(List.copyOf(exact), duration);
        } catch (Exception e) {
            SpotifyLyricsFeature.LOGGER.warn("lrclib search threw for artist='{}' title='{}': {}", artist, title, e.toString());
            return Fetched.UNREACHABLE;
        }
    }

    /** One listing as a {@link Candidate}, or null when it has no synced lyrics. */
    private Candidate candidate(JsonObject obj) {
        if (!obj.has("syncedLyrics") || obj.get("syncedLyrics").isJsonNull()) return null;
        List<LyricLine> lines = List.copyOf(parseLrc(obj.get("syncedLyrics").getAsString()));
        if (lines.isEmpty()) return null;
        return new Candidate(text(obj, "artistName"), text(obj, "trackName"), duration(obj), lines);
    }

    private static String text(JsonObject obj, String key) {
        try {
            return obj.has(key) && !obj.get(key).isJsonNull() ? HtmlEntities.decode(obj.get(key).getAsString()) : "";
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** lrclib's {@code /api/get}: a recording by artist, title and length. */
    private Candidate fetchByLength(String artist, String title, String album, long seconds) {
        try {
            String url = LRCLIB_GET_URL + "?artist_name=" + urlEncode(artist) + "&track_name=" + urlEncode(title)
                    + (album.isBlank() ? "" : "&album_name=" + urlEncode(album)) + "&duration=" + seconds;
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(java.time.Duration.ofSeconds(10)).GET().build();
            HttpResponse<String> response = ModNet.send(http, request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                return null;   // 404: lrclib has no recording of that length
            }
            JsonElement body = JsonParser.parseString(response.body());
            return body.isJsonObject() ? candidate(body.getAsJsonObject()) : null;
        } catch (Exception e) {
            SpotifyLyricsFeature.LOGGER.warn("lrclib get threw for artist='{}' title='{}': {}", artist, title, e.toString());
            return null;
        }
    }

    /** lrclib's {@code duration} (seconds) for a result, or 0 when missing or not a sane number. */
    private static double duration(JsonObject obj) {
        try {
            if (obj.has("duration") && !obj.get("duration").isJsonNull()) {
                double d = obj.get("duration").getAsDouble();
                return d > 0 && d < 24 * 3600 ? d : 0;
            }
        } catch (RuntimeException ignored) {
        }
        return 0;
    }

    private static boolean same(JsonObject obj, String key, String want) {
        if (want == null || want.isBlank()) {
            return true;
        }
        if (!obj.has(key) || obj.get(key).isJsonNull()) return false;
        return text(obj, key).trim().equalsIgnoreCase(want.trim());
    }

    private List<LyricLine> parseLrc(String lrc) {
        List<LyricLine> result = new ArrayList<>();
        for (String line : lrc.split("\n")) {
            Matcher m = LRC_LINE.matcher(line);
            if (m.matches()) {
                double time = Integer.parseInt(m.group(1)) * 60 + Double.parseDouble(m.group(2));
                LyricTiming.Parsed parsed = LyricTiming.parse(m.group(3), time);
                result.add(new LyricLine(time, parsed.text(), parsed));
            }
        }
        return result;
    }

    private static String urlEncode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
