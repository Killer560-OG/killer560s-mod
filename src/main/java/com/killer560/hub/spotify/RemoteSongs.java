package com.killer560.hub.spotify;

import com.killer560.hub.util.HtmlEntities;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.relay.RelayClient;
import com.killer560.hub.relay.RelayTap;
import com.killer560.hub.supporters.SlurFilter;
import com.killer560.hub.supporters.SupportersFeature;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Song Tag, receiving side: the song another mod user plays, drawn as its own line above their name. It arrives only
 * as a relay {@code data} packet with key {@link #KEY}; the relay-stamped {@code from}/{@code uuid} are the only trusted
 * sender info.
 * <p>
 * A packet is kept only when its sender is a supporter ({@link SupportersFeature#isSupporter}), rechecked on every
 * lookup. Everything in it is hostile: the value is capped at {@link #MAX_VALUE_CHARS}, every string is cleaned
 * ({@link #clean}), a slur in the artist or title hides the tag (in a lyric line it drops the line), and other swear
 * words are starred at YOUR Display Censor level. Each sender may update at most once per {@link #MIN_INTERVAL_MS}; at
 * most {@link #MAX_SENDERS} are kept; an entry expires {@link #EXPIRE_MS} after its last packet. Lines are built on the
 * render thread when the look changes, so the per-frame lookups ({@link #tagFor}, {@link #lyricFor}) normally allocate nothing.
 * <p>
 * A sender may also share its lyric line ({@code line}), how far into it ({@code into}, ms) and each word's start
 * ({@code words}, ms from the line's start).
 */
public final class RemoteSongs {

    public static final String KEY = "np.v1";
    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-spotify");
    /** The relay's own limit is 4 KB a message. */
    static final int MAX_VALUE_CHARS = 1024;
    /** A shared lyric line: at most this many characters and words, "into" and word offsets at most a minute. */
    static final int LINE_MAX = 120;
    static final int MAX_WORDS = 32;
    static final long MAX_INTO_MS = 60_000;
    /** A shared line stays this long after its last word starts, unless the next packet replaces it first. */
    static final long LINE_LINGER_MS = 8_000;
    static final int MAX_SENDERS = 64;
    static final int ARTIST_MAX = 48;
    static final int TITLE_MAX = 64;
    /** The drawn line, prefix excluded, is cut to this many characters with an ellipsis. */
    static final int DRAWN_MAX = 48;
    static final long MIN_INTERVAL_MS = 500;
    static final long EXPIRE_MS = 90_000;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final Pattern UUID_DASHLESS = Pattern.compile("[0-9a-fA-F]{32}");

    /** One sender's state; the built lines are cached until the viewer's look changes or the lit word moves. */
    static final class Entry {
        final UUID uuid;
        final String artist;
        final String title;
        /** The shared lyric line's words, how far into it when sent, each word's offset in ms (null: none lit), arrival time. */
        final List<String> words;
        final long intoMs;
        final int[] wordMs;
        final long atMs;
        // Render thread only.
        Component tag;
        int tagStyle = Integer.MIN_VALUE;
        Component lyric;
        int lyricStyle = Integer.MIN_VALUE;
        int lyricLit = -2;

        Entry(UUID uuid, String artist, String title, List<String> words, long intoMs, int[] wordMs, long atMs) {
            this.uuid = uuid;
            this.artist = artist;
            this.title = title;
            this.words = words;
            this.intoMs = intoMs;
            this.wordMs = wordMs;
            this.atMs = atMs;
        }
    }

    private static final Map<String, Entry> SONGS = new ConcurrentHashMap<>();
    /** When each sender's last packet was accepted, for the rate limit (kept after an "off"). */
    private static final Map<String, Long> LAST_ACCEPT = new ConcurrentHashMap<>();

    // testConnected stands in for a live relay socket.
    static volatile boolean testConnected;
    private static volatile long accepted;
    private static volatile long rejected;
    private static volatile String lastReject = "";

    private RemoteSongs() {
    }

    /** Relay worker thread. Never throws. */
    public static void onRelayData(String from, String uuid, JsonElement value) {
        String why;
        try {
            why = accept(from, uuid, value, System.currentTimeMillis());
        } catch (RuntimeException e) {
            why = "bad packet: " + e.getClass().getSimpleName();
        }
        if (why == null) {
            accepted++;
        } else {
            rejected++;
            if (!why.equals(lastReject) && !"too fast".equals(why)) {
                LOGGER.info("[SongTag] dropped a song from {}: {}", from, why);
            }
            lastReject = why;
        }
    }

    /** @return null when the packet was applied, otherwise why it was dropped. */
    static String accept(String from, String uuidText, JsonElement value, long now) {
        if (from == null || !NAME.matcher(from).matches()) return "bad sender name";
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null && from.equals(mc.player.getGameProfile().name())) return "own packet";
        UUID uuid = parseUuid(uuidText);
        if (uuid == null) return "no sender uuid";
        if (!SupportersFeature.isSupporter(uuid)) return "not a supporter";
        if (value == null || !value.isJsonObject()) return "not an object";
        if (value.toString().length() > MAX_VALUE_CHARS) return "too long";
        JsonObject obj = value.getAsJsonObject();
        String state = string(obj, "state");
        if ("off".equals(state)) {
            SONGS.remove(from);
            return null;
        }
        if (!"play".equals(state)) return "unknown state";
        Long last = LAST_ACCEPT.get(from);
        if (last != null && now - last < MIN_INTERVAL_MS) return "too fast";
        if (!SONGS.containsKey(from) && SONGS.size() >= MAX_SENDERS) return "too many senders";
        if (LAST_ACCEPT.size() > MAX_SENDERS * 4) {
            LAST_ACCEPT.clear();
        }
        LAST_ACCEPT.put(from, now);
        String artist = clean(string(obj, "artist"), ARTIST_MAX);
        String title = clean(string(obj, "title"), TITLE_MAX);
        String line = clean(string(obj, "line"), LINE_MAX);
        if (SlurFilter.isBlocked(title) || SlurFilter.isBlocked(artist)) {
            SONGS.remove(from);
            return "filtered";
        }
        if (!line.isEmpty() && SlurFilter.isBlocked(line)) {
            line = "";   // the song may stay; the line does not
        }
        List<String> words = line.isEmpty() ? List.of() : LyricTiming.parse(line, 0).words();
        if (words.size() > MAX_WORDS) {
            words = List.copyOf(words.subList(0, MAX_WORDS));
        }
        long into = Math.max(0, Math.min(MAX_INTO_MS, number(obj, "into")));
        int[] wordMs = words.isEmpty() ? null : offsets(obj.get("words"), words.size());
        if (title.isEmpty() && words.isEmpty()) {
            SONGS.remove(from);
            return "no title";
        }
        if (SONGS.put(from, new Entry(uuid, artist, title, words, into, wordMs, now)) == null) {
            LOGGER.info("[SongTag] showing {}'s song: {}", from, title.isEmpty() ? "(lyric line only)" : title);
        }
        return null;
    }

    /** A sender's word offsets: exactly one per word, each 0..60 s and never earlier than the one before; else null. */
    private static int[] offsets(JsonElement e, int n) {
        if (e == null || !e.isJsonArray() || e.getAsJsonArray().size() != n) return null;
        int[] out = new int[n];
        int prev = 0;
        for (int i = 0; i < n; i++) {
            JsonElement x = e.getAsJsonArray().get(i);
            if (!x.isJsonPrimitive() || !x.getAsJsonPrimitive().isNumber()) return null;
            double d = x.getAsDouble();
            if (!(d >= prev) || d > MAX_INTO_MS) return null;
            out[i] = (int) d;
            prev = out[i];
        }
        return out;
    }

    private static long number(JsonObject obj, String key) {
        JsonElement e = obj.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return 0;
        double d = e.getAsDouble();
        return Double.isFinite(d) ? (long) d : 0;
    }

    /** The live entry for {@code name}, or null: every gate checked again on every lookup. */
    private static Entry live(String name, UUID entityId) {
        if (name == null || entityId == null || SONGS.isEmpty() || !SongShareConfig.getInstance().isShowOthers()
                || !(testConnected || RelayClient.isConnected() || RelayTap.isConnected())) {
            return null;
        }
        Entry e = SONGS.get(name);
        if (e == null || !e.uuid.equals(entityId)) return null;
        if (System.currentTimeMillis() - e.atMs > EXPIRE_MS) {
            SONGS.remove(name, e);
            return null;
        }
        if (!SupportersFeature.isSupporter(entityId)) return null;
        return e;
    }

    /** The tag to draw above {@code name}'s nametag, or null. {@code entityId} must match the relay-stamped uuid. */
    public static Component tagFor(String name, UUID entityId) {
        Entry e = live(name, entityId);
        if (e == null || e.title.isEmpty()) return null;
        int style = SpotifyHudConfig.getInstance().getDisplayCensor().ordinal();
        if (e.tag == null || e.tagStyle != style) {
            e.tagStyle = style;
            e.tag = buildTag(SpotifyLyricsFeature.censorDisplay(e.artist), SpotifyLyricsFeature.censorDisplay(e.title));
        }
        return e.tag;
    }

    /**
     * The lyric line another player shares, in YOUR F5 colors and censor level, with the sung word lit when shared
     * (their "into" plus the time since arrival). Gone {@link #LINE_LINGER_MS} after the last word.
     */
    public static Component lyricFor(String name, UUID entityId) {
        Entry e = live(name, entityId);
        if (e == null || e.words.isEmpty() || SpotifyHudConfig.getInstance().lyricsHiddenNow()) return null;
        long t = e.intoMs + (System.currentTimeMillis() - e.atMs);
        int lastStart = e.wordMs == null ? 0 : e.wordMs[e.wordMs.length - 1];
        if (t > lastStart + LINE_LINGER_MS) return null;
        int lit = -1;
        if (e.wordMs != null) {
            for (int k = 0; k < e.wordMs.length && e.wordMs[k] <= t; k++) {
                lit = k;
            }
        }
        com.killer560.hub.gui.OverlayPalette p = com.killer560.hub.gui.OverlayThemes.menu();
        int style = SongTagDraw.styleKey(p);
        if (e.lyric == null || e.lyricStyle != style || e.lyricLit != lit) {
            e.lyricStyle = style;
            e.lyricLit = lit;
            e.lyric = SongTagDraw.buildLyric(e.words, lit, false, p);
            lastRemoteLyric = e.lyric == null ? "" : e.lyric.getString();
            lastRemoteLit = lit;
        }
        return e.lyric;
    }

    private static volatile String lastRemoteLyric = "";
    private static volatile int lastRemoteLit = -1;

    public static void forget(String name) {
        if (name != null) {
            SONGS.remove(name);
        }
    }

    /** The room changed or the socket went away. */
    static void clear() {
        SONGS.clear();
        LAST_ACCEPT.clear();
    }

    public static int tracked() { return SONGS.size(); }


    /** "♪ Title - Artist" in gray italic, plain literal text, never a sender-chosen style or event. */
    static Component buildTag(String artist, String title) { return buildTag(artist, title, -1); }

    /** The same line in {@code argb} instead of gray ({@code -1}: gray), still italic. */
    static Component buildTag(String artist, String title, int argb) {
        String line = artist.isEmpty() ? title : title + " - " + artist;
        if (line.codePointCount(0, line.length()) > DRAWN_MAX) {
            line = line.substring(0, line.offsetByCodePoints(0, DRAWN_MAX - 1)).stripTrailing() + "…";
        }
        if (argb == -1) return Component.literal("♪ " + line).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC);
        final int rgb = argb & 0xFFFFFF;
        return Component.literal("♪ " + line).withStyle(s -> s.withColor(rgb).withItalic(true));
    }

    /**
     * Another player's text made safe to draw: section-sign codes, control, format, private-use, unassigned, surrogate and
     * enclosing characters and invisible fillers dropped, combining marks limited to two in a row, whitespace collapsed,
     * at most {@code max} code points.
     */
    static String clean(String s, int max) {
        if (s == null || s.isEmpty()) return "";
        s = HtmlEntities.decode(s);   // before the cleaning and the slur filter
        StringBuilder b = new StringBuilder(Math.min(s.length(), max * 2));
        int n = 0;
        int marks = 0;
        boolean space = false;
        for (int i = 0; i < s.length() && n < max; ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '§') {
                if (i < s.length()) {
                    i += Character.charCount(s.codePointAt(i));
                }
                continue;
            }
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                space = true;
                continue;
            }
            int type = Character.getType(cp);
            if (type == Character.CONTROL || type == Character.FORMAT || type == Character.PRIVATE_USE
                    || type == Character.UNASSIGNED || type == Character.SURROGATE || type == Character.ENCLOSING_MARK
                    || cp == 0x115F || cp == 0x1160 || cp == 0x3164 || cp == 0xFFA0 || cp == 0x2800) {
                continue;
            }
            if (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK) {
                if (b.isEmpty() || ++marks > 2) continue;
            } else {
                marks = 0;
            }
            if (space && !b.isEmpty()) {
                b.append(' ');
                n++;
                if (n >= max) break;
            }
            space = false;
            b.appendCodePoint(cp);
            n++;
        }
        return b.toString().strip();
    }

    private static String string(JsonObject obj, String key) {
        JsonElement e = obj.get(key);
        return e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString() ? "" : e.getAsString();
    }

    static UUID parseUuid(String text) {
        if (text == null || text.isEmpty() || text.length() > 36) return null;
        try {
            if (UUID_DASHLESS.matcher(text).matches()) {
                return new UUID(Long.parseUnsignedLong(text.substring(0, 16), 16),
                        Long.parseUnsignedLong(text.substring(16), 16));
            }
            return text.length() == 36 ? UUID.fromString(text) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
