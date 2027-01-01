package com.killer560.hub.autoroutes;

import com.killer560.hub.dungeon.BoomWalls;
import com.killer560.hub.secretwaypoints.CryptScanner;
import com.killer560.hub.roomsim.RoomCaptureRotation;
import com.killer560.hub.roomsim.RoomLibrary;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Whether somebody already opened what a Superboom node is for, told from the captured room: then nothing is sent and nothing waited for. */
final class GoneWall {

    private static final double REACH = 4.5;
    private static final int BLAST = 3;

    private GoneWall() {
    }

    /** The first captured block on the node's look was wall or lid, is air now, and no wall or tomb stands in the blast around it. */
    static boolean gone(Minecraft client, RouteCoords.Frame frame, RouteNode boom) {
        if (frame == null || client.level == null) {
            return false;
        }
        if (!RoomLibrary.isReady()) {
            RoomLibrary.loadAsync();
            return false;
        }
        RoomLibrary.Room room = RoomLibrary.get(frame.roomName());
        if (room == null || RoomCaptureRotation.uncertainForRecording(room)) {
            return false;
        }
        int turn = RoomCaptureRotation.of(room);
        boolean side = turn == 90 || turn == 270;
        Vec3 eye = new Vec3(boom.x, boom.y + TeleportUtils.eyeHeight(false), boom.z);
        Vec3 look = Vec3.directionFromRotation(boom.pitch, boom.yaw);
        BlockPos last = null;
        for (double d = 0; d <= REACH; d += 0.05) {
            BlockPos at = BlockPos.containing(eye.add(look.scale(d)));
            if (at.equals(last)) {
                continue;
            }
            last = at;
            int[] c = RoomLibrary.rotateLocal(at.getX() + room.margin, at.getZ() + room.margin, side ? room.sizeZ : room.sizeX,
                    side ? room.sizeX : room.sizeZ, turn);
            short id = room.at(c[0], at.getY(), c[1]);
            if (id < 0) {
                return false;
            }
            String block = room.palette.get(id);
            if (!block.endsWith("air")) {
                // Anything else missing from the look says nothing about a wall.
                if (!block.contains("cracked_stone_bricks") && !block.contains("smooth_stone")) {
                    return false;
                }
                BlockPos real = RouteCoords.toRealBlock(frame, at);
                return client.level.isLoaded(real) && client.level.getBlockState(real).isAir() && !standsNear(client, real);
            }
        }
        return false;
    }

    private static boolean standsNear(Minecraft client, BlockPos around) {
        for (BlockPos p : BlockPos.betweenClosed(around.offset(-BLAST, -BLAST, -BLAST), around.offset(BLAST, BLAST, BLAST))) {
            if (BoomWalls.opens(client.level, p)) {
                return true;
            }
        }
        for (CryptScanner.Found f : CryptScanner.scan(client.level,
                new int[]{around.getX() - 16, around.getZ() - 16, around.getX() + 16, around.getZ() + 16})) {
            for (BlockPos p : f.blocks()) {
                if (Math.max(Math.max(Math.abs(p.getX() - around.getX()), Math.abs(p.getY() - around.getY())),
                        Math.abs(p.getZ() - around.getZ())) <= BLAST) {
                    return true;
                }
            }
        }
        return false;
    }
}
