package com.killer560.hub.roomsim;

import com.killer560.hub.util.ModPaths;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The sim's three room filters, each a {@link SimRoomFilter} saved in its own file and edited by the one Filters panel:
 * {@link #DESIGNER} (Map Designer list and Generate), {@link #PICKER} (Load a Room) and {@link #CYCLE} (which rooms
 * All Rooms' {@code /next} and {@code /back} step through).
 *
 * <p>Generate reads the designer's filter through {@link #generatorAllows}: the rooms every floor must have are never
 * filtered out, so a filter can narrow a floor but never make it invalid.
 */
public final class SimRoomFilters {

    public static final SimRoomFilter DESIGNER = new SimRoomFilter(SimRoomFilter.Use.DESIGNER,
            ModPaths.config("killer560smod-sim-designer-filters.json"));
    public static final SimRoomFilter PICKER = new SimRoomFilter(SimRoomFilter.Use.PICKER,
            ModPaths.config("killer560smod-sim-picker-filters.json"));
    public static final SimRoomFilter CYCLE = new SimRoomFilter(SimRoomFilter.Use.CYCLE,
            ModPaths.config("killer560smod-sim-allrooms-filters.json"));

    /** The rooms a generated floor must have; Generate ignores the filters for these. */
    public static final Set<String> REQUIRED = Set.of("ENTRANCE", "BLOOD", "FAIRY", "TRAP");

    private SimRoomFilters() {
    }


    /** Re-reads the designer's file. For the testkit. */
    public static void load() { DESIGNER.load(); }

    /** Re-reads all three filter files after a profile apply. */
    public static void reloadAll() {
        DESIGNER.load();
        PICKER.load();
        CYCLE.load();
    }

    /** The designer's filter back to none. */
    public static void reset() { DESIGNER.clear(); }

    public static int activeCount() { return DESIGNER.activeCount(); }

    public static boolean isDefault() { return DESIGNER.isDefault(); }

    /** Whether the designer's room list shows this room. */
    public static boolean listMatches(String name) { return DESIGNER.matches(name); }

    /** Whether Generate may put this room on a floor: {@link #listMatches}, but never refusing a required room. */
    public static boolean generatorAllows(String name) { return REQUIRED.contains(typeKey(name)) || listMatches(name); }

    /** How many puzzle rooms Generate can place: allowed by the designer's filter and a single tile. */
    public static int allowedPuzzleCount() {
        int n = 0;
        for (String name : puzzleNames()) {
            RoomLibrary.Room r = RoomLibrary.get(name);
            boolean single = r != null && Math.max(1, (r.sizeX - 1) / (RoomLibrary.TILE + 1)) == 1
                    && Math.max(1, (r.sizeZ - 1) / (RoomLibrary.TILE + 1)) == 1;
            if (single && listMatches(name)) {
                n++;
            }
        }
        return n;
    }


    public static String typeKey(String name) { return SimRoomFilter.typeKey(name); }

    public static String shapeKey(String name) { return SimRoomFilter.shapeKey(name); }

    /** Usable rooms in the library, by name - the "M" of "N of M rooms". */
    public static List<String> usableNames() {
        List<String> out = new ArrayList<>();
        for (String name : RoomLibrary.names()) {
            RoomLibrary.Room r = RoomLibrary.get(name);
            if (r != null && r.usable()) {
                out.add(name);
            }
        }
        return out;
    }

    /** The puzzle rooms in the library, sorted - what the Puzzles row lists. */
    public static List<String> puzzleNames() {
        List<String> out = new ArrayList<>();
        for (String name : usableNames()) {
            if ("PUZZLE".equals(typeKey(name))) {
                out.add(name);
            }
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }
}
