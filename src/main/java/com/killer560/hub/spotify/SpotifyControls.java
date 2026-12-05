package com.killer560.hub.spotify;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

import java.util.function.Consumer;

/**
 * Spotify Controls: play/pause, previous, next, seek and volume for the Spotify desktop app, sent as one line down
 * {@link SpotifyMediaSession}'s helper process through Windows' media controls (no account or Premium). Volume moves
 * Spotify's in-app slider through UI Automation when its window can be read, else its slider in the Windows mixer.
 *
 * <p>Seeking is relative to Spotify's own position (worked out by the helper); the lyric clock is moved at once
 * ({@link LyricsEngine#nudge}) and corrected by Spotify's reading of the seek.
 *
 * <p>Keys fire once per press in game with no screen open. All unbound by default.
 */
public final class SpotifyControls {

    public enum Action {
        PLAY_PAUSE("playPauseKey", "Play/Pause"),
        PREVIOUS("previousKey", "Previous"),
        REWIND("rewindKey", "Rewind"),
        SKIP_AHEAD("skipAheadKey", "Skip Ahead"),
        NEXT("nextKey", "Next"),
        VOLUME_UP("volumeUpKey", "Volume Up"),
        VOLUME_DOWN("volumeDownKey", "Volume Down");

        /** Config key of its key bind. */
        final String key;
        public final String label;

        Action(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    /** Test hook: where commands go instead of the helper; nothing reaches Spotify while set. */
    static volatile Consumer<String> testSink;
    /** Test hook: a key code read as held down (-1 = none). */
    static volatile int testHeldKey = -1;
    /** Test hook: what {@link #unavailableReason} answers instead of the live state ("" = available). */
    static volatile String testReason;

    private static volatile String lastCommand = "";
    private static volatile long commandCount;
    private static volatile long keyPresses;
    private static volatile String lastKeyAction = "";

    /** The last time a control was used or the Spotify tab was built; the helper is kept up for a while after. */
    private static volatile long lastUseMs;
    private static final long KEEP_ALIVE_MS = 120_000;

    private static boolean[] wasDown = new boolean[Action.values().length];

    private SpotifyControls() {
    }

    public static void register() {
        SpotifyControlsConfig.getInstance();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("SpotifyControls", SpotifyControls::tick));
    }

    private static void tick(Minecraft client) {
        SpotifyControlsConfig cfg = SpotifyControlsConfig.getInstance();
        // With a screen open nothing fires, but the held state is still tracked so the key that closed it is not a fresh press.
        boolean fire = client.player != null && McCompat.screen(client) == null;
        Action[] all = Action.values();
        for (Action a : all) {
            int code = cfg.getKey(a);
            boolean down = code != KeyUtil.NONE && (code == testHeldKey
                    || (client.getWindow() != null && KeyUtil.isBindDown(client.getWindow(), code)));
            if (fire && down && !wasDown[a.ordinal()]) {
                keyPresses++;
                lastKeyAction = a.name();
                String why = unavailableReason(a);
                if (why != null) {
                    ModChat.send("Spotify", ModChat.text(why));
                } else {
                    perform(a);
                }
            }
            wasDown[a.ordinal()] = down;
        }
    }

    /** Whether the Windows reader should run for the controls: a key is bound, or a control or the tab was just used. */
    static boolean sessionWanted(long nowMs) {
        return SpotifyControlsConfig.getInstance().anyKeyBound() || nowMs - lastUseMs < KEEP_ALIVE_MS;
    }

    /** The Spotify tab was opened: start the reader so the buttons know what Spotify allows, and read the volume. */
    public static void tabOpened() {
        lastUseMs = System.currentTimeMillis();
        if (testSink == null && SpotifyMediaSession.isWindows()) {
            SpotifyLyricsFeature.runOffThread(() -> {
                SpotifyMediaSession m = SpotifyLyricsFeature.media();
                if (m.volume() == -2) {
                    m.send("volq");
                } else {
                    m.ensureRunning();
                }
            });
        }
    }

    /** Does {@code action} now. Any thread; the pipe write happens off the render thread. */
    public static void perform(Action action) {
        SpotifyControlsConfig cfg = SpotifyControlsConfig.getInstance();
        switch (action) {
            case PLAY_PAUSE -> send("toggle");
            case NEXT -> send("next");
            case PREVIOUS -> send("prev");
            case REWIND -> seek(-cfg.getSeekSeconds() * 1000L);
            case SKIP_AHEAD -> seek(cfg.getSeekSeconds() * 1000L);
            case VOLUME_UP -> stepVolume(cfg.getVolumeStep());
            case VOLUME_DOWN -> stepVolume(-cfg.getVolumeStep());
        }
    }

    private static void seek(long deltaMs) {
        send("rel " + deltaMs);
        SpotifyLyricsFeature.nudge(deltaMs);
    }

    private static void stepVolume(int delta) {
        int now = volume();
        if (now >= 0) {
            setVolume(now + delta);
        } else {
            send("volrel " + delta);   // not known here yet: the helper reads Spotify's and moves it
        }
    }

    /** Sets Spotify's mixer volume (0-100) and remembers it. Saving is the caller's (the slider saves on release). */
    public static void setVolume(int percent) {
        int v = Math.max(0, Math.min(100, percent));
        SpotifyControlsConfig cfg = SpotifyControlsConfig.getInstance();
        cfg.setVolume(v);
        shownVolume = v;
        shownVolumeAtMs = System.currentTimeMillis();
        // A dragged slider calls this once per step; only the newest value is sent (a queued send is replaced).
        pendingVolume = v;
        if (testSink != null) {
            send("vol " + v);
            return;
        }
        if (!volumeQueued) {
            volumeQueued = true;
            lastUseMs = System.currentTimeMillis();
            SpotifyLyricsFeature.runOffThread(() -> {
                volumeQueued = false;
                send("vol " + pendingVolume);
            });
        }
    }

    private static volatile int pendingVolume;
    private static volatile boolean volumeQueued;

    /** The volume to show: one just set here (the reader lags), else Spotify's own, else the last set; -1 when unknown. */
    public static int volume() {
        if (System.currentTimeMillis() - shownVolumeAtMs < 1500) return shownVolume;
        int live = testSink != null ? -2 : SpotifyLyricsFeature.media().volume();
        return live >= 0 ? live : SpotifyControlsConfig.getInstance().getVolume();
    }

    private static volatile int shownVolume = -1;
    private static volatile long shownVolumeAtMs;

    private static void send(String command) {
        lastUseMs = System.currentTimeMillis();
        lastCommand = command;
        commandCount++;
        Consumer<String> sink = testSink;
        if (sink != null) {
            sink.accept(command);
            return;
        }
        SpotifyLyricsFeature.runOffThread(() -> {
            if (!SpotifyLyricsFeature.media().send(command)) {
                SpotifyLyricsFeature.LOGGER.info("Spotify control '{}' could not reach the Windows media reader", command);
            }
        });
    }

    /** Why {@code action} cannot work right now, or null when it can (button hover, and chat on a key press). */
    public static String unavailableReason(Action action) {
        String t = testReason;
        if (t != null) return t.isEmpty() ? null : t;
        if (!SpotifyMediaSession.isWindows()) return "Spotify controls need Windows and the Spotify desktop app.";
        SpotifyMediaSession m = SpotifyLyricsFeature.media();
        String state = m.state();
        if ("no Spotify session".equals(state)) {
            return SpotifyHudConfig.getInstance().getMusicSource() == SpotifyHudConfig.MusicSource.SPOTIFY
                    ? "Spotify is not open on this PC (Music Source is Spotify App Only)."
                    : "Nothing on this PC is playing music Windows knows about.";
        }
        if ((action == Action.VOLUME_UP || action == Action.VOLUME_DOWN) && !m.fromSpotify()) {
            return "Volume works for the Spotify app only; this is another player.";
        }
        if ("read failed".equals(state)) return "Windows' media controls did not answer for Spotify.";
        switch (action) {
            case PLAY_PAUSE:
                return m.allows(0) ? null : "Spotify does not allow play/pause right now.";
            case NEXT:
                return m.allows(1) ? null : "Spotify does not allow skipping right now (an ad, most likely).";
            case PREVIOUS:
                return m.allows(2) ? null : "Spotify does not allow going back right now (an ad, most likely).";
            case REWIND:
            case SKIP_AHEAD:
                return m.allows(3) ? null : "Spotify does not allow seeking right now (an ad, most likely).";
            default:
                return m.volume() == -1
                        ? "Spotify has not played any sound yet, so Windows has no volume for it. Play something first."
                        : null;
        }
    }
}
