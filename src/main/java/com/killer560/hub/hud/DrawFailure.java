package com.killer560.hub.hud;

import com.killer560.hub.util.FeatureGuard;

import java.util.HashSet;
import java.util.Set;

/**
 * A part of the HUD whose last draw threw. It rests for as long as it has been failing (the next frame at first, at most
 * a minute): one bad frame is never seen, and a broken part costs nothing and cannot leave its pose or scissor on what
 * draws after it every frame. Render thread only.
 */
final class DrawFailure {

    /** The parts the player was told about. */
    private static final Set<String> TOLD = new HashSet<>();

    private final long sinceMs = System.currentTimeMillis();
    private long retryAtMs;

    /** Logs a throw from {@code id}; {@code last} is what this gave for its draw before, null when that went well. */
    static DrawFailure of(DrawFailure last, String kind, String id, Throwable t) {
        FeatureGuard.caught(kind + " " + id, t);
        DrawFailure failing = last == null ? new DrawFailure() : last;
        long now = System.currentTimeMillis();
        long forMs = now - failing.sinceMs;
        failing.retryAtMs = now + Math.min(60_000L, forMs);
        if (forMs >= 3_000L && TOLD.add(kind + " " + id)) {
            FeatureGuard.tellPlayer("§cThe " + id + " " + kind + " keeps failing, so it is off for now. Please send a bug report.");
        }
        return failing;
    }

    boolean resting() {
        return System.currentTimeMillis() < retryAtMs;
    }
}
