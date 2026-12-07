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
}
