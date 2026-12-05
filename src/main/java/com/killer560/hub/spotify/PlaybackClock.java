package com.killer560.hub.spotify;

/**
 * How far into the current track Spotify is: a stopwatch that stops while Spotify is paused and is corrected to
 * Spotify's own position (from {@link SpotifyMediaSession}) whenever that disagrees by more than {@link #JUMP_MS}.
 *
 * <p>Not thread-safe; {@link LyricsEngine} holds its lock around every call. No Minecraft types.
 */
final class PlaybackClock {

    /** A disagreement with Spotify's position larger than this is a seek (or a late start), and the clock snaps to it. */
    static final long JUMP_MS = 1000;
    /** A disagreement larger than this on a new reading is drift and is corrected; below it the highlight is left alone. */
    static final long DRIFT_MS = 40;

    private long playedMs;
    /** Wall time playback last resumed, or -1 while paused. */
    private long playingSinceMs = -1;

    void start(long nowMs) {
        playedMs = 0;
        playingSinceMs = nowMs;
    }

    void pause(long nowMs) {
        if (playingSinceMs >= 0) {
            playedMs += Math.max(0, nowMs - playingSinceMs);
            playingSinceMs = -1;
        }
    }

    void resume(long nowMs) {
        if (playingSinceMs < 0) {
            playingSinceMs = nowMs;
        }
    }

    boolean running() { return playingSinceMs >= 0; }

    long elapsedMs(long nowMs) { return playedMs + (playingSinceMs < 0 ? 0 : Math.max(0, nowMs - playingSinceMs)); }

    /** Believes {@code realMs} when it differs by more than {@link #JUMP_MS}; true when the clock jumped. */
    boolean follow(long realMs, long nowMs) {
        long diff = realMs - elapsedMs(nowMs);
        if (Math.abs(diff) <= JUMP_MS) return false;
        playedMs = Math.max(0, realMs);
        if (playingSinceMs >= 0) {
            playingSinceMs = nowMs;
        }
        return true;
    }

    /** Sets the clock to {@code realMs} at {@code nowMs}, running or not as it was. */
    void set(long realMs, long nowMs) {
        playedMs = Math.max(0, realMs);
        if (playingSinceMs >= 0) {
            playingSinceMs = nowMs;
        }
    }

    /** Time played before {@link #sinceMs()}; the two parts a {@link LyricsEngine.Snapshot} carries. */
    long playedMs() { return playedMs; }

    /** Wall time playback last resumed, or 0 while paused (the Snapshot's convention). */
    long sinceMs() { return playingSinceMs < 0 ? 0 : playingSinceMs; }
}
