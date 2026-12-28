package com.killer560.hub.autosecret;

import com.killer560.hub.autoclear.RoomClearTable;

import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The rooms "Intentionally Insta Clear Bad Rooms" goes for (acbadrooms-1202, killer560 12-02: "rooms that are really awful
 * for a normal person to clear. Things like slime, things like crypt ... not small 1x1s or rooms with mini bosses"). A room is
 * bad when it is a mob room of two or more tiles, not a miniboss room, and the bundled clear table
 * ({@link RoomClearTable}, less its miniboss term) rates its mobs at {@link #MIN_SECONDS} or more: with the 2026-11-26 table
 * that is Crypt, Pit, Waterfall, Mines, Atlas, Bridges, Slime, Pirate, Lava Ravine, Layers, Pipes and Chambers (Gold, Mage,
 * Grass Ruin and Wizard sit at 4.0-4.2). Name a room in {@link #ADD} or {@link #REMOVE} to change the list by hand.
 */
final class BadRooms {

    /** Seconds the table gives a room's mobs alone (no miniboss) from which it counts as awful to clear. */
    static final double MIN_SECONDS = 4.4;
    /** Rooms that are bad whatever the table says. */
    static final Set<String> ADD = Set.of();
    /** Rooms that are never bad, whatever the table says. */
    static final Set<String> REMOVE = Set.of();

    private static volatile Set<String> byTable;

    private BadRooms() {
    }

    /**
     * Whether {@code room} is a bad room.
     * @param tiles the room's size in map tiles (1x1 is never bad)
     * @param type  the room database's type (only {@link AutopilotPlanner#instaType} rooms can be insta cleared)
     */
    static boolean is(String room, int tiles, String type) {
        if (room == null || REMOVE.contains(room) || InstaClearStore.excludedRoom(room) || !AutopilotPlanner.instaType(type) || tiles < 2 && !ADD.contains(room)) {
            return false;
        }
        return ADD.contains(room) || table().contains(room);
    }

    /** Every table room at or over {@link #MIN_SECONDS} (any size), sorted, for the log and the testkit. */
    static Set<String> table() {
        Set<String> t = byTable;
        if (t == null) {
            Set<String> out = new TreeSet<>();
            for (Map.Entry<String, Double> e : RoomClearTable.withoutMini().entrySet()) {
                if (e.getValue() >= MIN_SECONDS) {
                    out.add(e.getKey());
                }
            }
            byTable = t = Set.copyOf(out);
        }
        return t;
    }
}
