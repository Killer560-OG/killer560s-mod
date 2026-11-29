package com.killer560.hub.autoclear;

import com.killer560.hub.shared.RecordCatalog;

/**
 * Learned Room Costs (killer560, 2026-11-23): how long each room really took Auto Clear, by room name, kept in the shared
 * store ({@link RecordCatalog#ROOM_COSTS}: per room the last {@value #KEEP} clear times in seconds and a count). Recorded
 * where {@link RoomClock} ends a room as cleared; read by the clear-time estimate and Dungeons Autopilot's order
 * planner, which used one guess for every room. A room with fewer than {@value #MIN_SAMPLES} clears keeps the guess, so
 * nothing is invented. The store is a {@link CostSamples}.
 */
public final class RoomCosts {

    static final int KEEP = 9;
    static final int MIN_SAMPLES = 3;
    /** A "clear" shorter or longer than this was not a real room clear (a stale clock, a stuck run). */
    static final double MIN_SECONDS = 1.0;
    static final double MAX_SECONDS = 300.0;
    private static final CostSamples STORE = new CostSamples(RecordCatalog.ROOM_COSTS, KEEP, 200);

    private RoomCosts() {
    }

    /** The seconds {@code room} takes to clear: its median once it has {@link #MIN_SAMPLES} clears, else {@code guess}. */
    public static double seconds(String room, double guess) {
        if (!AutoClearConfig.getInstance().isLearnedRoomCosts()) {
            return guess;
        }
        double[] m = STORE.median(room);
        return m != null && m[1] >= MIN_SAMPLES ? m[0] : guess;
    }

    /** How many clears the room's figure rests on (0 unknown). */
    public static int samples(String room) {
        return STORE.count(room);
    }

    /** A room was cleared in {@code seconds}: kept, and the record saved off this thread. */
    public static void record(String room, double seconds) {
        if (room != null && seconds >= MIN_SECONDS && seconds <= MAX_SECONDS) {
            STORE.add(room, seconds);
        }
    }

    /** Testkit: forgets what is in memory and reads the file again (what a restart does). */
    public static void reloadForTest() {
        STORE.reloadForTest();
    }
}
