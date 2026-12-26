package com.killer560.hub.dungeon;

import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;

import java.util.List;

/**
 * The dungeon's rooms and boss state for every feature: which room he stands in, its identity and rotation, whether he is
 * in the boss. The Dungeon Map's scanner answers through {@link Rooms} (set at boot); without it only the boss phase from
 * {@link DungeonState} is known and no room is.
 */
public final class DungeonModel {

    /** Grid cells per side (rooms and the connectors between them). */
    public static final int GRID = 11;
    /** World x and z of the grid's first cell center. */
    public static final int START_X = -185;
    public static final int START_Z = -185;

    /** What the room scanner knows. Indices are grid cells, {@code x + z * GRID}. */
    public interface Rooms {
        boolean isInBoss();

        int currentRoomIndex();

        RoomEntry currentRoomEntry();

        /** {@code [clayX, clayZ, rotation]} of his room, or null while its identity or rotation is unknown. */
        int[] currentRoomClayAndRotation();

        /** Bumped on every grid reset, so per-run state can be dropped. */
        int resetGeneration();

        RoomEntry roomEntryAt(int idx);

        /** {@code [minX, minZ, maxX, maxZ]} of the room holding the cell. */
        int[] roomWorldBounds(int idx);

        /** {@code [mainIdx, clayX, clayZ, rotation]} per identified room with a known rotation. */
        List<int[]> identifiedRoomsWithRotation();

        boolean hasRoomStates();

        boolean isRoomCleared(int idx);

        String roomNameAt(double x, double z);

        String currentRoomType();

        /** The floor's secret total from the room database, or 0 until every room is identified and revealed. */
        default int knownSecretTotal() { return 0; }

        /** Room tiles the dungeon's own map shows cleared, counted as Hypixel's "Completed Rooms" counts them (Blood's only when asked for); 0 without that map. */
        default int clearedTiles(boolean withBlood) { return 0; }
    }

    private static final Rooms NONE = new Rooms() {
        @Override public boolean isInBoss() { return DungeonState.isBossPhaseActive(); }
        @Override public int currentRoomIndex() { return -1; }
        @Override public RoomEntry currentRoomEntry() { return null; }
        @Override public int[] currentRoomClayAndRotation() { return null; }
        @Override public int resetGeneration() { return 0; }
        @Override public RoomEntry roomEntryAt(int idx) { return null; }
        @Override public int[] roomWorldBounds(int idx) {
            int x = START_X + (idx % GRID) * 16;
            int z = START_Z + (idx / GRID) * 16;
            return new int[]{x - 16, z - 16, x + 16, z + 16};
        }
        @Override public List<int[]> identifiedRoomsWithRotation() { return List.of(); }
        @Override public boolean hasRoomStates() { return false; }
        @Override public boolean isRoomCleared(int idx) { return false; }
        @Override public String roomNameAt(double x, double z) { return null; }
        @Override public String currentRoomType() { return null; }
    };

    private static Rooms rooms = NONE;

    private DungeonModel() {
    }

    public static void install(Rooms source) {
        rooms = source == null ? NONE : source;
    }

    /** In (or entered this run) the current floor's boss room, or the boss phase is on. */
    public static boolean isInBoss() { return rooms.isInBoss(); }

    public static int knownSecretTotal() { return rooms.knownSecretTotal(); }

    public static int clearedTiles(boolean withBlood) { return rooms.clearedTiles(withBlood); }

    /** His grid cell, or -1 in the boss or outside the grid. */
    public static int currentRoomIndex() { return rooms.currentRoomIndex(); }

    public static RoomEntry currentRoomEntry() { return rooms.currentRoomEntry(); }

    public static int[] currentRoomClayAndRotation() { return rooms.currentRoomClayAndRotation(); }

    public static int resetGeneration() { return rooms.resetGeneration(); }

    public static RoomEntry roomEntryAt(int idx) { return rooms.roomEntryAt(idx); }

    public static int[] roomWorldBounds(int idx) { return rooms.roomWorldBounds(idx); }

    public static List<int[]> identifiedRoomsWithRotation() { return rooms.identifiedRoomsWithRotation(); }

    public static boolean hasRoomStates() { return rooms.hasRoomStates(); }

    public static boolean isRoomCleared(int idx) { return rooms.isRoomCleared(idx); }

    public static String roomNameAt(double x, double z) { return rooms.roomNameAt(x, z); }

    public static String currentRoomType() { return rooms.currentRoomType(); }
}
