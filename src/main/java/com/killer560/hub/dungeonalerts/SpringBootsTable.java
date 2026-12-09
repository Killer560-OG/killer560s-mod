package com.killer560.hub.dungeonalerts;

/** Hypixel's Spring Boots: the charge note pitches and the jump height each note count gives. The HUD and the sim read the same table. */
public final class SpringBootsTable {

    static final float[] HIGH_PITCHES = {0.82539684f, 0.8888889f, 0.93650794f, 1.0476191f, 1.1746032f, 1.3174603f, 1.7777778f};
    static final float LOW_PITCH = 0.6984127f;
    static final float[] RESET_PITCHES = {0.0952381f, 1.6984127f};
    private static final float[] HEIGHTS = {
            0.0f, 3.0f, 6.5f, 9.0f, 11.5f, 13.5f, 16.0f, 18.0f, 19.0f,
            20.5f, 22.5f, 25.0f, 26.5f, 28.0f, 29.0f, 30.0f, 31.0f, 33.0f,
            34.0f, 35.5f, 37.0f, 38.0f, 39.5f, 40.0f, 41.0f, 42.5f, 43.5f,
            44.0f, 45.0f, 46.0f, 47.0f, 48.0f, 49.0f, 50.0f, 51.0f, 52.0f,
            53.0f, 54.0f, 55.0f, 56.0f, 57.0f, 58.0f, 59.0f, 60.0f, 61.0f
    };

    /** The pitch of Hypixel's charge note number {@code n} (0 first): two lows, then the highs in order, repeating
     *  (the table counts any high once each, so a long charge repeats them). For the sim's Spring Boots. */
    public static float notePitch(int n) {
        return n < 2 ? LOW_PITCH : HIGH_PITCHES[(n - 2) % HIGH_PITCHES.length];
    }

    /** The launch sound's pitch ({@code FIREWORK_ROCKET_LAUNCH}), which also resets the count. */
    public static final float LAUNCH_PITCH = 1.6984127f;

    /** The most charge notes the table knows. */
    public static final int MAX_NOTES = 44;

    /** The jump height, in blocks, that {@code notes} charge notes give (the HUD's count). */
    public static float heightFor(int notes) {
        return HEIGHTS[Math.max(0, Math.min(HEIGHTS.length - 1, notes))];
    }

    private SpringBootsTable() {
    }
}
