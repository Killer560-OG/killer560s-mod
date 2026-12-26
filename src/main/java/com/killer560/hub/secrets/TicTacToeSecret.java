package com.killer560.hub.secrets;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.puzzlesolvers.PuzzleCoords;
import com.killer560.hub.roomdatabase.RoomEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * Tic Tac Toe's secret chest, which stands in one of two places. Only the room's blocks tell which.
 * <ul>
 * <li>At the room database's spot: a chest, or air until he is some seven blocks from it.
 * <li>Locked away: that spot is wall, the chest stands behind a wooden door and a lever beside the board opens both. With the lever up the
 *     chest only answers "That chest is locked!"; once it is down the chest opens at once and the door is gone about 25 ticks later.
 * </ul>
 * The first layout has a lever as well, behind bars. It is not needed for the secret, so no feature clicks it.
 */
public final class TicTacToeSecret {

    public static final String ROOM = "Tic Tac Toe";

    private static final BlockPos LEVER = new BlockPos(7, 69, 13);
    private static final List<RoomEntry.Pos> CHEST = List.of(pos(15, 70, 29));
    /** The part of the door he walks through, two blocks deep. */
    private static final BlockPos DOOR_FROM = new BlockPos(15, 69, 25);
    private static final BlockPos DOOR_TO = new BlockPos(15, 70, 26);

    /** The locked-away layout as its blocks stand now. {@code shut}: the lever is still up. */
    public record Locked(BlockPos lever, BlockPos chest, boolean shut, boolean doorOpen) {
    }

    private static final long ROOM_REFRESH_MS = 250;
    private static int[] room;
    private static int roomGeneration = -1;
    private static long roomAtMs;

    private TicTacToeSecret() {
    }

    private static RoomEntry.Pos pos(int x, int y, int z) {
        RoomEntry.Pos p = new RoomEntry.Pos();
        p.x = x;
        p.y = y;
        p.z = z;
        return p;
    }

    /** This floor's Tic Tac Toe room in its locked-away layout, whichever room he stands in; null in the other layout. Client thread. */
    public static Locked locked() {
        Level level = Minecraft.getInstance().level;
        long now = System.currentTimeMillis();
        int generation = DungeonModel.resetGeneration();
        if (generation != roomGeneration || now - roomAtMs >= ROOM_REFRESH_MS) {
            roomGeneration = generation;
            roomAtMs = now;
            room = null;
            for (int[] r : DungeonModel.identifiedRoomsWithRotation()) {
                RoomEntry entry = DungeonModel.roomEntryAt(r[0]);
                if (entry != null && ROOM.equals(entry.name)) {
                    room = new int[]{r[1], r[2], r[3]};
                }
            }
        }
        return room == null || level == null ? null : locked(level, room);
    }

    private static Locked locked(Level level, int[] clayAndRotation) {
        BlockPos lever = PuzzleCoords.real(LEVER, clayAndRotation);
        BlockPos chest = PuzzleCoords.real(CHEST.get(0), clayAndRotation);
        BlockState leverState = level.getBlockState(lever);
        if (!leverState.is(Blocks.LEVER) || !(level.getBlockState(chest).getBlock() instanceof ChestBlock)) {
            return null;
        }
        boolean doorOpen = true;
        for (BlockPos p : BlockPos.betweenClosed(PuzzleCoords.real(DOOR_FROM, clayAndRotation), PuzzleCoords.real(DOOR_TO, clayAndRotation))) {
            doorOpen &= level.getBlockState(p).getCollisionShape(level, p).isEmpty();
        }
        return new Locked(lever, chest, !leverState.getValue(LeverBlock.POWERED), doorOpen);
    }

    /** Whether {@code chest} is the secret chest while its lever is still up: no click opens it. */
    public static boolean isShut(BlockPos chest) {
        Locked l = locked();
        return l != null && l.shut() && l.chest().equals(chest);
    }

    /** Whether a lever in {@code roomName} may be flicked: in Tic Tac Toe only the one that opens the secret chest, while it is up. */
    public static boolean mayFlick(String roomName, BlockPos lever) {
        if (!ROOM.equals(roomName)) return true;
        Locked l = locked();
        return l != null && l.shut() && l.lever().equals(lever);
    }

    /** What to go to for {@code chest}: its lever while that or its door still shuts it away, else the chest itself. */
    public static BlockPos step(BlockPos chest) {
        Locked l = locked();
        return l != null && l.chest().equals(chest) && (l.shut() || !l.doorOpen()) ? l.lever() : chest;
    }

    /** A room's chest secrets, room-relative: the database's own, or Tic Tac Toe's locked-away one where that is the chest that stands there. */
    public static List<RoomEntry.Pos> chests(RoomEntry entry, int clayX, int clayZ, int rotation) {
        Level level = Minecraft.getInstance().level;
        if (ROOM.equals(entry.name) && level != null && locked(level, new int[]{clayX, clayZ, rotation}) != null) {
            return CHEST;
        }
        return entry.secretCoords == null ? null : entry.secretCoords.chest;
    }
}
