package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** What room is where, for a floor the sim built, in the shape Secret Waypoints consumes; positions use the same transform as {@link SimSecrets}. */
public final class SimRoomIndex {

    /**
     * One placed room.
     *
     * @param clayX the corner the room database's relative coordinates are measured from, at this rotation
     * @param rotation the DATABASE rotation, not the paste rotation: they differ by the capture's own turn ({@link RoomCaptureRotation})
     * @param cells the 11x11 grid cells this room covers
     * @param gridX grid coordinates of the top-left cell; {@link SimRoomPuzzles} recomputes the clay corner from it at another rotation
     * @param pasteRotation the rotation the room was pasted at, which decides its footprint
     */
    public record Placed(String name, int clayX, int clayZ, int rotation, int[] cells,
                         int gridX, int gridZ, int pasteRotation) {
    }

    private static final List<Placed> ROOMS = new CopyOnWriteArrayList<>();
    /** Bumped on every change, so a reader can cache what it derives from {@link #placed()} ({@code SimStaticWater}). */
    private static volatile int version = 0;

    private SimRoomIndex() {
    }

    /** Forgets the floor. Called before a build, so a new floor never shows the last one's waypoints. */
    public static void clear() {
        ROOMS.clear();
        version++;
    }

    /** Changes whenever the placed rooms do. */
    public static int version() { return version; }

    /** Records a placed room. */
    public static void add(RoomLibrary.Room room, int gridX, int gridZ, int rotation) { add(room, gridX, gridZ, rotation, null); }

    /** Records a placed room on the tile cells the MAP gives it (an L is not its bounding box); null tileCells means the whole box. */
    public static void add(RoomLibrary.Room room, int gridX, int gridZ, int rotation, int[] tileCells) {
        if (room == null) return;
        // Must match what SimSecrets did, or the waypoints point where the secrets are not.
        int dbRotation = Math.floorMod(rotation + RoomCaptureRotation.of(room), 360);
        int[] clay = SimSecrets.clayCorner(room, gridX, gridZ, rotation, dbRotation);
        int tilesX = (rotation == 90 || rotation == 270)
                ? tiles(room.sizeZ) : tiles(room.sizeX);
        int tilesZ = (rotation == 90 || rotation == 270)
                ? tiles(room.sizeX) : tiles(room.sizeZ);
        List<Integer> cells = new ArrayList<>();
        if (tileCells != null) {
            for (int c : tileCells) {
                int gx = c % DungeonLayout.GRID;
                int gz = c / DungeonLayout.GRID;
                if (c >= 0 && gz < DungeonLayout.GRID && (gx & 1) == 0 && (gz & 1) == 0 && !cells.contains(c)) {
                    cells.add(c);
                }
            }
        } else {
            for (int a = 0; a < tilesX; a++) {
                for (int b = 0; b < tilesZ; b++) {
                    int gx = gridX + a * 2;
                    int gz = gridZ + b * 2;
                    if (gx >= 0 && gz >= 0 && gx < DungeonLayout.GRID && gz < DungeonLayout.GRID) {
                        cells.add(gz * DungeonLayout.GRID + gx);
                    }
                }
            }
        }
        int[] cellArray = new int[cells.size()];
        for (int i = 0; i < cellArray.length; i++) {
            cellArray[i] = cells.get(i);
        }
        ROOMS.add(new Placed(room.name, clay[0], clay[1], dbRotation, cellArray, gridX, gridZ, rotation));
        version++;
    }

    /** Every placed room on the floor, in paste order. Read by {@link SimRoomPuzzles} to arm the puzzles. */
    public static List<Placed> placed() { return List.copyOf(ROOMS); }

    /**
     * Re-records one room's corner and rotation when its own furniture disagreed with the recovered turn
     * ({@link SimRoomPuzzles#bestAnchor}); called during {@link SimRoomPuzzles#armFloor}, before the floor is published.
     *
     * @return whether a room at that cell was found and updated
     */
    public static boolean correct(int gridX, int gridZ, int clayX, int clayZ, int rotation) {
        for (int i = 0; i < ROOMS.size(); i++) {
            Placed p = ROOMS.get(i);
            if (p.gridX() != gridX || p.gridZ() != gridZ) continue;
            ROOMS.set(i, new Placed(p.name(), clayX, clayZ, rotation, p.cells(), p.gridX(), p.gridZ(),
                    p.pasteRotation()));
            version++;
            return true;
        }
        return false;
    }

    private static int tiles(int size) { return Math.max(1, (size - 1) / (RoomLibrary.TILE + 1)); }

    /** Every placed room, in the {@code {id, clayX, clayZ, rotation}} shape Secret Waypoints already reads. */
    public static List<int[]> identifiedRoomsWithRotation() {
        // One snapshot per call: these are read on the render thread while a rebuild clears and refills ROOMS on
        // the server thread, and a size check followed by get(i) on the live list can throw between the two.
        List<Placed> rooms = List.copyOf(ROOMS);
        List<int[]> out = new ArrayList<>(rooms.size());
        for (int i = 0; i < rooms.size(); i++) {
            Placed p = rooms.get(i);
            out.add(new int[]{i, p.clayX(), p.clayZ(), p.rotation()});
        }
        return out;
    }

    /** The room database entry for a placed room, or null when that room is not in the database. */
    public static RoomEntry roomEntryAt(int id) {
        List<Placed> rooms = List.copyOf(ROOMS);
        if (id < 0 || id >= rooms.size()) return null;
        return RoomDatabase.lookupByName(rooms.get(id).name());
    }

    /** Whether a placed room covers a grid cell. */
    public static boolean roomHasCell(int id, int cell) {
        List<Placed> rooms = List.copyOf(ROOMS);
        if (id < 0 || id >= rooms.size()) return false;
        for (int c : rooms.get(id).cells()) {
            if (c == cell) return true;
        }
        return false;
    }

    /** The name of the room covering a grid cell, or null. */
    public static String nameAtCell(int cell) {
        for (Placed p : ROOMS) {
            for (int c : p.cells()) {
                if (c == cell) return p.name();
            }
        }
        return null;
    }

    public static int size() { return ROOMS.size(); }

    private static final List<Placed> VIEW = java.util.Collections.unmodifiableList(ROOMS);

    /** The placed rooms without a copy, for a per-tick reader. Iterate with for-each (snapshot iterator); never index. */
    public static List<Placed> placedView() { return VIEW; }
}
