package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Finding the mob a name-tag armor stand belongs to, and whether the player can see it (Golden Goblin, Beeheemoth). */
public final class NameTagMobs {

    private NameTagMobs() {
    }

    /** The mob a name-tag stand rides above: the entity with the id before it, else the nearest living one under it. */
    public static LivingEntity mobUnder(Minecraft client, ArmorStand stand) {
        Entity prev = client.level.getEntity(stand.getId() - 1);
        if (prev instanceof LivingEntity l && !(prev instanceof ArmorStand) && prev != client.player
                && horizontalSq(prev, stand) < 2.25 && stand.getY() - prev.getY() > -1.0 && stand.getY() - prev.getY() < 4.0) {
            return l;
        }
        AABB below = stand.getBoundingBox().inflate(0.75, 0, 0.75).expandTowards(0, -3.5, 0);
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity e : client.level.getEntities(stand, below)) {
            if (e instanceof LivingEntity l && !(e instanceof ArmorStand) && e != client.player) {
                double d = e.distanceToSqr(stand);
                if (d < bestD) {
                    bestD = d;
                    best = l;
                }
            }
        }
        return best;
    }

    private static double horizontalSq(Entity a, Entity b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return dx * dx + dz * dz;
    }

    public static boolean visible(Minecraft client, Vec3 eye, LivingEntity mob) {
        for (Vec3 to : new Vec3[]{mob.getEyePosition(), mob.getBoundingBox().getCenter()}) {
            if (client.level.clip(new ClipContext(eye, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                    client.player)).getType() == HitResult.Type.MISS) {
                return true;
            }
        }
        return false;
    }
}
