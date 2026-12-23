package com.killer560.hub.spotify;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Spotify HUD settings ({@link SpotifyHud}); the HUD's position and scale live in {@code HudConfig}. Off by default.
 */
public final class SpotifyHudConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-spotifyhud.json");

    private static volatile SpotifyHudConfig instance;

    /** Volatile: the lyrics poll thread reads it to decide whether to poll at all. */
    private volatile boolean hudEnabled = false;
    private boolean showLyrics = false;
    private boolean wordHighlight = true;
    private boolean hideWhenPaused = false;
    /** Volatile: the poll thread reads it. */
    private volatile boolean hideLyricsInDungeons = false;
    /** Smooth Lyric Scroll: the lyric rows slide up when a line ends instead of jumping. */
    private boolean smoothScroll = true;
    /** Word-Timed Lyrics: ask Kugou for a time per word. Volatile: the lyrics thread reads it. */
    private volatile boolean wordTimedLyrics = true;
    /** Video Captions: with no synced lyrics found, look the video up online for its captions. Volatile: the lyrics thread reads it. */
    private volatile boolean videoCaptions = false;
    /** Always Show Controls: the control row is drawn all the time, not only with chat open and the mouse over it. */
    private boolean alwaysShowControls = false;
    /** Display Censor: what the HUD, the F5 lines and shared lines star out (chat lyrics keep their own filter). Volatile: the relay thread reads it. */
    private volatile ProfanityLevel displayCensor = ProfanityLevel.MINIMAL;
    /** Volatile: the poll thread reads it. */
    private volatile MusicSource musicSource = MusicSource.MUSIC_PLAYERS;

    /** Which player the feature follows, through Windows' media controls. Spotify's desktop app always comes first. */
    public enum MusicSource {
        /** Not offered any more; a saved value loads as MUSIC_PLAYERS. */
        SPOTIFY("Spotify App Only"),
        /** Also any other player that tells Windows what it plays, and a browser tab that names an album. */
        MUSIC_PLAYERS("Music Players"),
        /** Anything playing that tells Windows about it, plain browser videos included. */
        ANYTHING("Anything Playing");

        public final String label;

        MusicSource(String label) {
            this.label = label;
        }

        /** The sources the menu offers. */
        public static MusicSource[] offered() { return new MusicSource[]{MUSIC_PLAYERS, ANYTHING}; }
    }

    private SpotifyHudConfig() {
    }

    public static SpotifyHudConfig getInstance() {
        SpotifyHudConfig cfg = instance;
        if (cfg == null) {
            load();
            cfg = instance;
        }
        return cfg;
    }

    public static synchronized void load() {
        SpotifyHudConfig cfg = new SpotifyHudConfig();
        if (Files.exists(CONFIG_PATH)) {
            try {
                JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                cfg.hudEnabled = ConfigJson.getBool(obj, "hudEnabled", cfg.hudEnabled);
                cfg.showLyrics = ConfigJson.getBool(obj, "showLyrics", cfg.showLyrics);
                cfg.wordHighlight = ConfigJson.getBool(obj, "wordHighlight", cfg.wordHighlight);
                cfg.hideWhenPaused = ConfigJson.getBool(obj, "hideWhenPaused", cfg.hideWhenPaused);
                cfg.hideLyricsInDungeons = ConfigJson.getBool(obj, "hideLyricsInDungeons", cfg.hideLyricsInDungeons);
                cfg.smoothScroll = ConfigJson.getBool(obj, "smoothScroll", cfg.smoothScroll);
                cfg.wordTimedLyrics = ConfigJson.getBool(obj, "wordTimedLyrics", cfg.wordTimedLyrics);
                cfg.videoCaptions = ConfigJson.getBool(obj, "videoCaptions", cfg.videoCaptions);
                cfg.alwaysShowControls = ConfigJson.getBool(obj, "alwaysShowControls", cfg.alwaysShowControls);
                cfg.displayCensor = ConfigJson.getEnum(obj, "displayCensor", ProfanityLevel.class, cfg.displayCensor);
                cfg.setMusicSource(ConfigJson.getEnum(obj, "musicSource", MusicSource.class, cfg.musicSource));
            } catch (Exception e) {
                SpotifyLyricsFeature.LOGGER.warn("Could not read Spotify HUD config: {}", e.getMessage());
            }
        }
        instance = cfg;
    }

    public void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            JsonObject obj = new JsonObject();
            obj.addProperty("hudEnabled", hudEnabled);
            obj.addProperty("showLyrics", showLyrics);
            obj.addProperty("wordHighlight", wordHighlight);
            obj.addProperty("hideWhenPaused", hideWhenPaused);
            obj.addProperty("smoothScroll", smoothScroll);
            obj.addProperty("hideLyricsInDungeons", hideLyricsInDungeons);
            obj.addProperty("wordTimedLyrics", wordTimedLyrics);
            obj.addProperty("videoCaptions", videoCaptions);
            obj.addProperty("alwaysShowControls", alwaysShowControls);
            obj.addProperty("displayCensor", displayCensor.name());
            obj.addProperty("musicSource", musicSource.name());
            Files.writeString(CONFIG_PATH, GSON.toJson(obj), StandardCharsets.UTF_8);
        } catch (Exception e) {
            SpotifyLyricsFeature.LOGGER.warn("Could not save Spotify HUD config: {}", e.getMessage());
        }
    }

    public boolean isHudEnabled() { return hudEnabled; }

    public void setHudEnabled(boolean hudEnabled) { this.hudEnabled = hudEnabled; }

    public boolean isShowLyrics() { return showLyrics; }

    public void setShowLyrics(boolean showLyrics) { this.showLyrics = showLyrics; }

    public boolean isWordHighlight() { return wordHighlight; }

    public void setWordHighlight(boolean wordHighlight) { this.wordHighlight = wordHighlight; }

    public boolean isHideWhenPaused() { return hideWhenPaused; }

    public void setHideWhenPaused(boolean hideWhenPaused) { this.hideWhenPaused = hideWhenPaused; }

    public boolean isHideLyricsInDungeons() { return hideLyricsInDungeons; }

    public void setHideLyricsInDungeons(boolean hide) { this.hideLyricsInDungeons = hide; }

    /** Whether no lyric line may show right now: the switch is on and this is a dungeon, boss included. */
    public boolean lyricsHiddenNow() { return hideLyricsInDungeons && com.killer560.hub.secrets.DungeonState.isInDungeon(); }

    public boolean isSmoothScroll() { return smoothScroll; }

    public void setSmoothScroll(boolean smoothScroll) { this.smoothScroll = smoothScroll; }

    public boolean isWordTimedLyrics() { return wordTimedLyrics; }

    public void setWordTimedLyrics(boolean wordTimedLyrics) { this.wordTimedLyrics = wordTimedLyrics; }

    public boolean isVideoCaptions() { return videoCaptions; }

    public void setVideoCaptions(boolean videoCaptions) { this.videoCaptions = videoCaptions; }

    public boolean isAlwaysShowControls() { return alwaysShowControls; }

    public void setAlwaysShowControls(boolean alwaysShowControls) { this.alwaysShowControls = alwaysShowControls; }

    public ProfanityLevel getDisplayCensor() { return displayCensor; }

    public void setDisplayCensor(ProfanityLevel level) { this.displayCensor = level == null ? ProfanityLevel.MINIMAL : level; }

    public MusicSource getMusicSource() { return musicSource; }

    public void setMusicSource(MusicSource source) {
        this.musicSource = source == null || source == MusicSource.SPOTIFY ? MusicSource.MUSIC_PLAYERS : source;
    }
}
