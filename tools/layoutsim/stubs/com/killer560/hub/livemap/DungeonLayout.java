package com.killer560.hub.livemap;

/** Offline stand-in: the grid size and door codes the layout and SimWitherDoors read (values as the real one). */
public final class DungeonLayout {
    public static final int GRID = 11;

    public static net.minecraft.core.BlockPos cellCenter(int idx) {
        throw new UnsupportedOperationException("offline");
    }

    public static final int DOOR_NONE = 0;
    public static final int DOOR_NORMAL = 1;
    public static final int DOOR_WITHER = 2;
    public static final int DOOR_BLOOD = 3;
    public static final int DOOR_ENTRANCE = 4;
}
