package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import net.minecraft.core.BlockPos;

/** Room-relative <-> real coordinate shorthands on top of
 *  {@link RoomDatabase#toRealCoord}/{@link RoomDatabase#toRelativeCoord}, the same transform every existing solver
 *  uses. {@code clayAndRotation} is {@code DungeonModel.currentRoomClayAndRotation()}. */
public final class PuzzleCoords {

    private PuzzleCoords() {
    }

    /**
     * A room-relative coordinate in the world. The y carries the sim's floor shift ({@code SimAltitude}), which
     * {@link RoomDatabase#toRealCoord} does not; it is zero outside the sim.
     */
    public static BlockPos real(int x, int y, int z, int[] clayAndRotation) {
        RoomEntry.Pos relative = new RoomEntry.Pos();
        relative.x = x;
        relative.y = y + com.killer560.hub.livemap.DungeonLayout.simYOffset() + simRoomNudge();
        relative.z = z;
        return RoomDatabase.toRealCoord(relative, clayAndRotation[0], clayAndRotation[1], clayAndRotation[2]);
    }

    /** A single room's own measured vertical correction on top of the floor's shift (published by {@code SimRoomPuzzles}; almost always zero). */
    private static int simRoomNudge() {
        if (!com.killer560.hub.roomsim.SimState.isActive()) return 0;
        RoomEntry room = com.killer560.hub.dungeon.DungeonModel.currentRoomEntry();
        return room == null ? 0 : com.killer560.hub.roomsim.SimRoomPuzzles.dyFor(room.name);
    }

    public static BlockPos real(BlockPos relative, int[] clayAndRotation) {
        return real(relative.getX(), relative.getY(), relative.getZ(), clayAndRotation);
    }

    /** The same, for a database {@link RoomEntry.Pos} (a secret's coordinates). */
    public static BlockPos real(RoomEntry.Pos relative, int[] clayAndRotation) {
        return real(relative.x, relative.y, relative.z, clayAndRotation);
    }

    /** The inverse, undoing the same shift - see {@link #real(int, int, int, int[])}. */
    public static BlockPos relative(BlockPos real, int[] clayAndRotation) {
        RoomEntry.Pos pos = RoomDatabase.toRelativeCoord(real, clayAndRotation[0], clayAndRotation[1], clayAndRotation[2]);
        return new BlockPos(pos.x,
                pos.y - com.killer560.hub.livemap.DungeonLayout.simYOffset() - simRoomNudge(), pos.z);
    }
}
