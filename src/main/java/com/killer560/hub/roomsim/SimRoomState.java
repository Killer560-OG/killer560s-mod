package com.killer560.hub.roomsim;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-room map states the sim decides for itself, today "this puzzle was failed" (painted red as on Hypixel's map).
 * Keyed by room NAME since a room spans several cells; read on the render thread and written on the client tick, hence
 * the concurrent map. Cleared by {@link SimRoomPuzzles} when a floor is built.
 */
public final class SimRoomState {

    /** Room name to a {@code DungeonMapScanner.STATE_*} value. */
    private static final Map<String, Integer> STATES = new ConcurrentHashMap<>();

    /** {@code DungeonMapScanner.STATE_FAILED}, a literal because that class is package-private to {@code livemap}. */
    private static final int STATE_FAILED = 3;

    private SimRoomState() {
    }

    /** Every room back to no opinion - for a new floor or leaving the sim. */
    public static void clear() { STATES.clear(); }

    /** This room's puzzle was failed: paint it red. */
    public static void markFailed(String roomName) {
        // Ice Fill and Ice Path have no failed state on Hypixel, so they are never painted red.
        if ("Ice Fill".equalsIgnoreCase(roomName) || "Ice Path".equalsIgnoreCase(roomName)) return;
        if (roomName != null && !roomName.isBlank()) {
            STATES.put(roomName, STATE_FAILED);
        }
    }

    /** This room's puzzle was restarted (an Architect's First Draft, or a reset): back to normal. */
    public static void clearRoom(String roomName) {
        if (roomName != null) {
            STATES.remove(roomName);
        }
    }

    /** The rooms currently painted failed. */
    public static java.util.List<String> failedRooms() {
        java.util.List<String> out = new java.util.ArrayList<>();
        STATES.forEach((room, state) -> {
            if (state == STATE_FAILED) {
                out.add(room);
            }
        });
        return out;
    }

    /** {@code DungeonMapScanner.STATE_CLEARED} - the white checkmark. Literal for the same reason as {@link #STATE_FAILED}. */
    private static final int STATE_CLEARED = 1;

    /**
     * Every starred mob of this room is dead: paint its checkmark (a failed puzzle room stays failed). Called by
     * {@link SimMobs}.
     *
     * @return true when this call is what cleared it
     */
    public static boolean markCleared(String roomName) {
        if (roomName == null || roomName.isBlank() || STATES.containsKey(roomName)) return false;
        STATES.put(roomName, STATE_CLEARED);
        return true;
    }

    public static boolean isCleared(String roomName) {
        return roomName != null && STATES.getOrDefault(roomName, -1) == STATE_CLEARED;
    }

    public static boolean isFailed(String roomName) {
        return roomName != null && STATES.getOrDefault(roomName, -1) == STATE_FAILED;
    }

    /**
     * @return the {@code DungeonMapScanner.STATE_*} the sim wants this room painted as, or -1 when it has no
     *         opinion and the map should decide for itself
     */
    public static int stateFor(String roomName) {
        if (roomName == null) return -1;
        int state = STATES.getOrDefault(roomName, -1);
        // A solved puzzle is asked of the puzzle each time (SimPuzzles.isRoomComplete) so a reset puts it back: green, or
        // white while a secret of the room (Tic Tac Toe's chest) is still to be found, as on Hypixel.
        if (state != STATE_FAILED && com.killer560.hub.roomsim.puzzles.SimPuzzles.isRoomComplete(roomName)) {
            return secretsLeft(roomName) ? STATE_CLEARED : STATE_GREEN;
        }
        // A cleared room with every secret found is green wherever he is when the last registers: the action bar count only
        // covers the room he stands in, so this uses the server's per-room count (SimScore.foundInRoom).
        return state == STATE_CLEARED && roomComplete(roomName) ? STATE_GREEN : state;
    }

    /** Every secret of this room found this run, by the sim server's own per-room count. A room with none is green at once, as on Hypixel. */
    private static boolean roomComplete(String roomName) {
        com.killer560.hub.roomdatabase.RoomEntry entry = com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(roomName);
        return entry != null && SimScore.foundInRoom(roomName) >= entry.secrets;
    }

    private static boolean secretsLeft(String roomName) {
        com.killer560.hub.roomdatabase.RoomEntry entry = com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(roomName);
        return entry != null && SimScore.foundInRoom(roomName) < entry.secrets;
    }

    /** {@code DungeonMapScanner.STATE_GREEN} - the green checkmark. Literal for the same reason as {@link #STATE_FAILED}. */
    private static final int STATE_GREEN = 0;
}
