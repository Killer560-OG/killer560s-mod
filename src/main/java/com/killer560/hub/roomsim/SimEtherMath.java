package com.killer560.hub.roomsim;

import com.killer560.hub.dungeon.SimHost;
import com.killer560.hub.livemap.autoclear.LevelEtherGrid;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** The sim's etherwarp math, answered by the movement library ({@code dungeon.SimHost.ether}). */
final class SimEtherMath implements SimHost.Ether {
    @Override
    public double eye() { return TeleportUtils.eyeHeight(true); }

    @Override
    public SimHost.Ray ray(Level level, double x0, double y0, double z0, double x1, double y1, double z1) {
        TeleportUtils.RaycastResult hit = TeleportUtils.traverseVoxels(level, x0, y0, z0, x1, y1, z1, true);
        return new SimHost.Ray(hit.succeeded(), hit.pos(), hit.state());
    }

    @Override
    public double standY(Level level, BlockPos target) { return TeleportUtils.standYOn(level, target); }

    @Override
    public int mirrorFloor(ServerLevel level, int minX, int minZ, int maxX, int maxZ) {
        return LevelEtherGrid.mirror(level, minX, minZ, maxX, maxZ);
    }

    @Override
    public void dropMirror() { LevelEtherGrid.dropMirror(); }
}
