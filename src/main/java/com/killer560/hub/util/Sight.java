package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Whether the eye has a clear line to one entity (middle, top or bottom), looked at again every 4 ticks. */
public final class Sight {

    private long at;
    private int id;
    private boolean looked, clear;

    public boolean to(Minecraft mc, Entity e) {
        if (mc.level == null || mc.player == null) {
            return false;
        }
        long now = mc.level.getGameTime();
        if (!looked || id != e.getId() || Math.abs(now - at) >= 4) {
            looked = true;
            id = e.getId();
            at = now;
            AABB b = e.getBoundingBox();
            Vec3 mid = b.getCenter();
            clear = open(mc, mid) || open(mc, new Vec3(mid.x, b.maxY - 0.05, mid.z))
                    || open(mc, new Vec3(mid.x, b.minY + 0.05, mid.z));
        }
        return clear;
    }

    private static boolean open(Minecraft mc, Vec3 to) {
        return mc.level.clip(new ClipContext(mc.player.getEyePosition(), to, ClipContext.Block.VISUAL,
                ClipContext.Fluid.NONE, mc.player)).getType() == HitResult.Type.MISS;
    }
}
