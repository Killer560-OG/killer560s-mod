package com.killer560.hub.spotify;

import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Client-side glue for the Spotify Lyrics feature: settings, party detection, and the
 * poll-and-send loop. Runs entirely inside the mod - no companion process to start or manage.
 */
public final class SpotifyLyricsFeature {

    public static final Logger LOGGER = ModLog.get("killer560smod-spotify");

    // "enabled" is the Send Lyrics To Chat switch (chat posting only; the HUD has its own). Defaults are repeated in
    // loadConfig() as the missing-key fallback: keep them in agreement.
    public static volatile boolean enabled = false;
    public static volatile ChatDestination chatDestination = ChatDestination.PARTY;
    public static volatile boolean fullLyrics = false;
    public static volatile ProfanityLevel profanityLevel = ProfanityLevel.ALL;

    private static final Path CONFIG_FILE =
            ModPaths.config("spotify-lyrics-lastfm.json");

    private static final LyricsEngine ENGINE = new LyricsEngine();
    private static final SpotifyDesktopSource DESKTOP = new SpotifyDesktopSource();
    /** Spotify's position, length, pause state and cover from Windows' media controls (a background helper). */
    private static final SpotifyMediaSession MEDIA = new SpotifyMediaSession();

    /** How often the Spotify window is read; a track seen late delays every line of that song by the same amount. */
    private static final long POLL_MS = 250;
    private static volatile String lastSentLyric = "";

    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-spotify-lyrics");
        t.setDaemon(true);
        return t;
    });

    private SpotifyLyricsFeature() {
    }

    public static void init() {
        loadConfig();
        SpotifyHudConfig.load();
        // Cheap at 250 ms: the window handle and pid lookup are cached, so an unchanged poll is two syscalls.
        SCHEDULER.scheduleAtFixedRate(SpotifyLyricsFeature::safeTick, 250, POLL_MS, TimeUnit.MILLISECONDS);
        // A changed media reading is taken at once, not on the next beat.
        MEDIA.onChange(SpotifyLyricsFeature::pollSoon);
    }

    private static final java.util.concurrent.atomic.AtomicBoolean POLL_QUEUED = new java.util.concurrent.atomic.AtomicBoolean();

    /** One extra poll on the poll thread, however many readings ask for it before it runs. */
    private static void pollSoon() {
        if (POLL_QUEUED.compareAndSet(false, true)) {
            SCHEDULER.execute(() -> {
                POLL_QUEUED.set(false);
                safeTick();
            });
        }
    }

    /** A throw out of a scheduleAtFixedRate task silently cancels every later run, so nothing may escape tick(). */
    private static void safeTick() {
        try {
            tick();
        } catch (Throwable t) {
            LOGGER.warn("Spotify poll tick failed: {}", String.valueOf(t));
        }
    }


    public static void loadConfig() {
        try {
            if (Files.exists(CONFIG_FILE)) {
                JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_FILE)).getAsJsonObject();
                // Per-key reads: only a bad key falls back to its default.
                enabled = ConfigJson.getBool(obj, "enabled", false);
                chatDestination = ConfigJson.getEnum(obj, "chatDestination", ChatDestination.class, ChatDestination.PARTY);
                fullLyrics = ConfigJson.getBool(obj, "fullLyrics", false);
                profanityLevel = ConfigJson.getEnum(obj, "profanityLevel", ProfanityLevel.class, ProfanityLevel.ALL);
            }
        } catch (Exception e) {
            LOGGER.warn("Could not read Spotify Lyrics config: {}", e.getMessage());
        }
    }

    public static void saveConfig() {
        try {
            Files.createDirectories(CONFIG_FILE.getParent());
            JsonObject obj = new JsonObject();
            obj.addProperty("enabled", enabled);
            obj.addProperty("chatDestination", chatDestination.name());
            obj.addProperty("fullLyrics", fullLyrics);
            obj.addProperty("profanityLevel", profanityLevel.name());
            Files.writeString(CONFIG_FILE, new Gson().toJson(obj));
        } catch (Exception e) {
            LOGGER.warn("Could not save Spotify Lyrics config: {}", e.getMessage());
        }
    }

    /** Send Lyrics To Chat: whether lyric lines (or the song title) are posted to the chosen chat. */
    public static boolean isSendLyricsToChat() { return enabled; }

    public static void setSendLyricsToChat(boolean send) { enabled = send; }


    private static void tick() {
        // The HUD and Song Tag share this poll, so it runs while any of them is on; only chat sending needs
        // Send Lyrics To Chat. Lyrics are fetched only for the consumers that show them.
        boolean hud = SpotifyHudConfig.getInstance().isHudEnabled();
        SongShareConfig tag = SongShareConfig.getInstance();
        boolean sharing = tag.isShareSong();
        // The F5 lines and a shared lyric line need the lyrics too (Song In F5's pause timeout reads the lyric state).
        boolean lyricsWanted = enabled || hud || tag.isLyricsOverHead() || tag.isSongInF5()
                || (sharing && tag.getShareWhat().lyrics());
        // Other players are only seen through Windows' media controls, so the helper runs whenever they are allowed.
        boolean otherPlayers = SpotifyHudConfig.getInstance().getMusicSource() != SpotifyHudConfig.MusicSource.SPOTIFY;
        MEDIA.setSourceMode(SpotifyHudConfig.getInstance().getMusicSource().ordinal());
        // Spotify Controls use the same helper: it stays up while a key is bound and for two minutes after use.
        boolean controls = SpotifyControls.sessionWanted(System.currentTimeMillis());
        if (!lyricsWanted && !sharing) {
            if (controls) {
                MEDIA.ensureRunning();
            } else {
                MEDIA.stop();   // no helper process while nothing reads it
            }
            ENGINE.forgetNowPlaying();
            return;
        }
        if (lyricsWanted || controls || otherPlayers) {
            MEDIA.ensureRunning();
        } else {
            MEDIA.stop();
        }
        ENGINE.setFetchLyrics(lyricsWanted);
        ENGINE.poll(DESKTOP, lyricsWanted || otherPlayers ? MEDIA : null, fullLyrics);
        if (!enabled) return;

        // The sim has no public chat to leak into, so the Skyblock and party gates are lifted there and the lyric prints locally.
        boolean inSim = com.killer560.hub.dungeon.SimHooks.isActive();

        // Checks the location directly, not SkyblockGate.allows() (which lets the mod's own screens through).
        if (!inSim && com.killer560.hub.util.SkyblockGate.isEnabled()
                && !com.killer560.hub.util.SkyblockGate.isOnSkyblock()) {
            return;
        }
        String lyric = ENGINE.getCurrentLyric();
        if (lyric.isEmpty() || lyric.equals(lastSentLyric)) return;
        lastSentLyric = lyric;

        boolean isTrackChange = ENGINE.isCurrentLyricTransition();
        if (!isTrackChange && !fullLyrics) return;
        if (!inSim && chatDestination == ChatDestination.PARTY && !com.killer560.hub.leapmenu.PartyTracker.inParty()) return;

        sendToChat(applyProfanityFilter(lyric), inSim);
    }

    /** Hypixel and the vanilla packet accept at most 256 characters; a command and illegal characters are not allowed. */
    private static final int MAX_CHAT_CHARS = 256;

    /**
     * What may go to a chat: no section signs or control characters (the server kicks for them), no leading slash
     * (with the plain destination a lyric starting with "/" would run as a command), and short enough that the
     * prefix plus the line fits the 256-character limit (a longer string makes the packet encoder throw).
     */
    public static String chatSafe(String message, String prefix) {
        StringBuilder sb = new StringBuilder(message.length());
        for (int i = 0; i < message.length(); i++) {
            char c = message.charAt(i);
            if (c == '§' || c < 32 || c == 127) {
                c = ' ';
            }
            sb.append(c);
        }
        String s = sb.toString().strip();
        int start = 0;
        while (start < s.length() && s.charAt(start) == '/') {
            start++;
        }
        s = s.substring(start).strip();
        int max = Math.max(0, MAX_CHAT_CHARS - prefix.length());
        if (s.length() > max) {
            s = s.substring(0, max).strip();
        }
        return s;
    }

    /** Test hook: a frozen wall time for the HUD and the F5 lyric (0 = the real clock). */
    static volatile long testNowMs;

    /** The wall time the HUD and the F5 lyric line run the lyric clock at; one source so they always agree. */
    public static long nowMs() {
        long t = testNowMs;
        return t > 0 ? t : System.currentTimeMillis();
    }

    /** How long a pause may last before the HUD and the F5 lines go away whatever the settings say. */
    public static final long PAUSE_HIDE_MS = 60_000;
    // Render thread only (the HUD and the F5 lines both ask from there): when the pause they see began, 0 while playing.
    private static long pausedSinceMs;
    private static String pausedTitle = "";
    private static volatile boolean pauseHidden;

    /** Whether {@code snap} has been paused for more than {@link #PAUSE_HIDE_MS}. Render thread. */
    public static boolean pausedTooLong(LyricsEngine.Snapshot snap) {
        if (snap == null || snap.kind() != NowPlaying.Kind.PAUSED || !snap.hasTrack()) {
            pausedSinceMs = 0;
            pauseHidden = false;
            return false;
        }
        long now = nowMs();
        // Keyed by title and stop position, not "paused last frame": nothing may draw while it plays, and a stale
        // start would hide the next pause at once.
        String key = snap.title() + "|" + snap.playedMs();
        if (pausedSinceMs == 0 || now < pausedSinceMs || !key.equals(pausedTitle)) {
            pausedSinceMs = now;
            pausedTitle = key;
        }
        pauseHidden = now - pausedSinceMs > PAUSE_HIDE_MS;
        return pauseHidden;
    }

    // Display Censor: one cache per level, so a frame that draws the same words again allocates nothing.
    @SuppressWarnings("unchecked")
    private static final java.util.Map<String, String>[] CENSORED = new java.util.Map[]{
            new java.util.concurrent.ConcurrentHashMap<String, String>(),
            new java.util.concurrent.ConcurrentHashMap<String, String>(),
            new java.util.concurrent.ConcurrentHashMap<String, String>()};

    /** {@code text} as the HUD and the F5 lines show it: starred at the Display Censor level. Any thread. */
    public static String censorDisplay(String text) { return censor(text, SpotifyHudConfig.getInstance().getDisplayCensor()); }

    /** {@code text} starred at {@code level}, cached. */
    public static String censor(String text, ProfanityLevel level) {
        if (text == null || text.isEmpty() || level == null || level == ProfanityLevel.NONE) return text == null ? "" : text;
        java.util.Map<String, String> cache = CENSORED[level.ordinal()];
        String hit = cache.get(text);
        if (hit != null) return hit;
        String out = filterProfanity(text, level);
        if (cache.size() > 4096) {
            cache.clear();
        }
        cache.put(text, out);
        return out;
    }

    /** Test hook: what {@link #snapshot()} answers instead of the engine's (null = the engine's). */
    static volatile LyricsEngine.Snapshot testSnapshot;

    /** What the Spotify HUD draws: the last poll's state, safe to read from the render thread. */
    public static LyricsEngine.Snapshot snapshot() {
        LyricsEngine.Snapshot t = testSnapshot;
        return t != null ? t : ENGINE.snapshot();
    }

    /** The Windows media-session helper, which Spotify Controls also send through. */
    static SpotifyMediaSession media() { return MEDIA; }

    /** Runs {@code task} on the Spotify poll thread, so a pipe write or a process start never stalls a frame. */
    static void runOffThread(Runnable task) {
        SCHEDULER.execute(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                LOGGER.warn("Spotify task failed: {}", String.valueOf(t));
            }
        });
    }

    /** Moves the lyric clock by {@code deltaMs} at once, for a seek a control just sent. */
    static void nudge(long deltaMs) { runOffThread(() -> ENGINE.nudge(deltaMs, System.currentTimeMillis())); }

    /** The current track's cover from Windows' media controls, or null; any thread. */
    public static SpotifyMediaSession.Cover cover() { return MEDIA.cover(); }

    /** Why Spotify cannot be read right now, or an empty string when it can (nothing to show then). */
    public static String sourceProblem() { return DESKTOP.available() ? "" : DESKTOP.unavailableReason(); }

    /** What the last poll saw Spotify doing, or null when nothing polls (chat lyrics, the HUD and Share My Song all off). */
    public static NowPlaying nowPlaying() { return ENGINE.lastNowPlaying(); }

    private static void sendToChat(String raw, boolean localOnly) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.player == null) return;
        String message = chatSafe(raw, localOnly ? "" : chatDestination.prefix);
        if (message.isEmpty()) return;
        if (localOnly) {
            // In the sim /pc is an unknown command, so the line is printed locally.
            client.execute(() -> com.killer560.hub.util.ModChat.send("Lyrics",
                    com.killer560.hub.util.ModChat.text(message)));
            return;
        }
        if (chatDestination == ChatDestination.MOD_CHAT) {
            client.execute(() -> com.killer560.hub.modchat.ModChatChannel.sendLine(message));
            return;
        }
        String full = chatDestination.prefix + message;
        client.execute(() -> {
            // client.player was read on the poll thread; it may be gone by the time this runs on the main thread.
            if (client.player != null) {
                client.player.connection.sendChat(full);
            }
        });
    }


    private static final Set<String> MINIMAL_BANNED_WORDS;
    static {
        Set<String> w = new HashSet<>(Arrays.asList(
                "nigger", "nigga", "niggas",
                "spic", "spics",
                "chink", "chinks",
                "kike", "kikes",
                "cracker",
                "wetback",
                "beaner",
                "gook",
                "raghead", "towelhead",
                "honky",
                "wop",
                "kraut",
                "fag", "faggot", "faggots",
                "dyke", "dykes",
                "tranny",
                "retard", "retarded", "retards",
                "spastic"
        ));
        // Minimal is slurs only; the swears are in All.
        MINIMAL_BANNED_WORDS = Collections.unmodifiableSet(w);
    }

    private static final Set<String> ALL_BANNED_WORDS;
    static {
        Set<String> w = new HashSet<>(MINIMAL_BANNED_WORDS);
        w.addAll(Arrays.asList(
                "cocksucker",
                "motherfucker", "motherfucking",
                "dick", "dicks", "dickhead",
                "thot",
                "drug", "drugs",
                "fuck", "fucking", "fucked", "fucker", "fucks",
                "shit", "shitting", "shitty", "bullshit", "shithead",
                "ass", "asshole", "jackass", "dumbass", "smartass",
                "bitch", "bitches", "bitchy",
                "cunt", "cunts",
                "cock", "cocks",
                "pussy", "pussies",
                "bastard", "bastards",
                "jizz", "cum",
                "twat", "twats",
                "wank", "wanker", "wanked", "wanking",
                "bollocks",
                "arse", "arsehole",
                "slut", "sluts",
                "whore", "whores",
                "skank"
        ));
        ALL_BANNED_WORDS = Collections.unmodifiableSet(w);
    }

    private static final Pattern WORD_PATTERN = Pattern.compile("[\\w']+|[^\\w']+");

    private static String applyProfanityFilter(String input) { return filterProfanity(input, profanityLevel); }

    /** Stars out every word {@code level} bans after its first letter. Song Tag runs other players' text through it at
     *  {@link ProfanityLevel#ALL}. */
    public static String filterProfanity(String input, ProfanityLevel level) {
        if (input == null || input.isEmpty() || level == ProfanityLevel.NONE) return input == null ? "" : input;

        Set<String> banned = (level == ProfanityLevel.MINIMAL) ? MINIMAL_BANNED_WORDS : ALL_BANNED_WORDS;

        StringBuilder out = new StringBuilder(input.length());
        Matcher m = WORD_PATTERN.matcher(input);
        while (m.find()) {
            String token = m.group();
            if (Character.isLetter(token.charAt(0))) {
                String stripped = token.replaceAll("[^a-zA-Z]", "").toLowerCase();
                if (banned.contains(stripped)) {
                    out.append(token.charAt(0));
                    for (int i = 1; i < token.length(); i++) out.append('*');
                    continue;
                }
            }
            out.append(token);
        }
        return out.toString();
    }
}
