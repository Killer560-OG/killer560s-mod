package com.killer560.hub.livemap;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomEntry;

import java.util.List;

/** The Dungeon Map's scanner answering {@link DungeonModel}. */
public final class LiveMapRooms implements DungeonModel.Rooms {
    @Override public boolean isInBoss() { return LiveMapFeature.isInBoss(); }
    @Override public int currentRoomIndex() { return LiveMapFeature.currentRoomIndex(); }
    @Override public RoomEntry currentRoomEntry() { return LiveMapFeature.currentRoomEntry(); }
    @Override public int[] currentRoomClayAndRotation() { return LiveMapFeature.currentRoomClayAndRotation(); }
    @Override public int resetGeneration() { return LiveMapFeature.resetGeneration(); }
    @Override public RoomEntry roomEntryAt(int idx) { return LiveMapFeature.roomEntryAt(idx); }
    @Override public int[] roomWorldBounds(int idx) { return LiveMapFeature.roomWorldBounds(idx); }
    @Override public List<int[]> identifiedRoomsWithRotation() { return LiveMapFeature.identifiedRoomsWithRotation(); }
    @Override public boolean hasRoomStates() { return LiveMapFeature.hasRoomStates(); }
    @Override public boolean isRoomCleared(int idx) { return LiveMapFeature.isRoomCleared(idx); }
    @Override public String roomNameAt(double x, double z) { return LiveMapFeature.roomNameAt(x, z); }
    @Override public String currentRoomType() { return LiveMapFeature.currentRoomType(); }

    private int scan = -1;
    private int done;
    private int doneBlood;

    /** Hypixel counts every tile of a cleared room, Fairy and Blood too, but not the Entrance; its map puts the mark on one of them. Counted again only when the map changed. */
    @Override public int clearedTiles(boolean withBlood) {
        if (!DungeonMapScanner.isCalibratedInThisWorld()) {
            return 0;
        }
        if (scan != DungeonMapScanner.version()) {
            scan = DungeonMapScanner.version();
            done = 0;
            doneBlood = 0;
            for (LiveMapFeature.RoomGroup g : LiveMapFeature.groupsView()) {
                String type = LiveMapFeature.roomTypeOfIndex(g.mainIdx);
                if ("ENTRANCE".equals(type)) {
                    continue;
                }
                for (int t : g.tiles) {
                    int state = DungeonMapScanner.stateAt(t);
                    if (state == DungeonMapScanner.STATE_GREEN || state == DungeonMapScanner.STATE_CLEARED) {
                        if ("BLOOD".equals(type)) {
                            doneBlood += g.tiles.length;
                        } else {
                            done += g.tiles.length;
                        }
                        break;
                    }
                }
            }
        }
        return withBlood ? done + doneBlood : done;
    }

    /**
     * The floor's secret total from the room database, or 0 while any of it is unknown: a room with no database entry,
     * one the map has not revealed to the player ({@link MapPainter#identityRevealed}, so a legit map leaks nothing), or
     * a door whose far room is not on the map yet. The Score Calculator uses it until Hypixel's own total is available.
     */
    @Override public int knownSecretTotal() {
        List<LiveMapFeature.RoomGroup> list = LiveMapFeature.groupsView();
        boolean[] onMap = new boolean[LiveMapFeature.GRID * LiveMapFeature.GRID];
        int total = 0;
        for (LiveMapFeature.RoomGroup g : list) {
            if (g.entry == null || g.entry.name == null || g.entry.name.equals(RoomStatus.hiddenForTest)
                    || !MapPainter.identityRevealed(g)) {
                return 0;
            }
            total += g.entry.secrets;
            for (int t : g.tiles) {
                onMap[t] = true;
            }
        }
        if (list.isEmpty()) {
            return 0;
        }
        for (int idx = 0; idx < onMap.length; idx++) {
            int gx = idx % LiveMapFeature.GRID;
            int gz = idx / LiveMapFeature.GRID;
            if ((gx + gz) % 2 == 0) {
                continue; // not a door/gap cell
            }
            if (LiveMapFeature.grid[idx] != LiveMapFeature.Tile.UNKNOWN && LiveMapFeature.grid[idx] != LiveMapFeature.Tile.ROOM || DungeonMapScanner.kindAt(idx) == DungeonMapScanner.KIND_DOOR) {
                int a = gx % 2 == 1 ? idx - 1 : idx - LiveMapFeature.GRID;
                int b = gx % 2 == 1 ? idx + 1 : idx + LiveMapFeature.GRID;
                if (!onMap[a] || !onMap[b]) {
                    return 0;
                }
            }
        }
        return total;
    }
}
