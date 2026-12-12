package com.killer560.hub.qolvisuals;

import com.killer560.hub.util.NoLimit;
import com.killer560.hub.util.SkyblockGate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/**
 * QoL Visuals' cached state and decisions for its render mixins. Render only: nothing is sent and no entity changes.
 * The settings are folded into plain fields by {@link QolVisualsConfig}, so each hook is one field read while its switch
 * is off. Ranges are measured to the nearest edge of the entity's box.
 */
public final class QolVisuals {

    private static volatile double nameSq = Double.MAX_VALUE;
    private static volatile double standSq = Double.MAX_VALUE;
    private static volatile Set<Object> hidden = Set.of();
    private static volatile boolean noTilt;
    private static volatile boolean noWater;
    private static volatile boolean noWall;

    /** Counts of what each hook actually did (testkit evidence). */
    public static volatile long namesCulled;
    public static volatile long standsCulled;
    public static volatile long particlesHidden;
    public static volatile long tiltsCanceled;
    public static volatile long watersCanceled;
    public static volatile long wallsCanceled;

    private QolVisuals() {
    }

    static void update(boolean on, int nameRange, int standRange, boolean explosions, boolean swirls, boolean fireworks,
                       boolean glyphs, boolean splashes, boolean tilt, boolean water, boolean wall) {
        nameSq = on && nameRange != NoLimit.NONE ? (double) nameRange * nameRange : Double.MAX_VALUE;
        standSq = on && standRange != NoLimit.NONE ? (double) standRange * standRange : Double.MAX_VALUE;
        Set<Object> h = new HashSet<>();
        if (on && explosions) {
            h.add(ParticleTypes.EXPLOSION);
            h.add(ParticleTypes.EXPLOSION_EMITTER);
        }
        if (on && swirls) {
            h.add(ParticleTypes.ENTITY_EFFECT);
            h.add(ParticleTypes.EFFECT);
            h.add(ParticleTypes.INSTANT_EFFECT);
            h.add(ParticleTypes.WITCH);
        }
        if (on && fireworks) {
            h.add(ParticleTypes.FIREWORK);
            h.add(ParticleTypes.FLASH);
        }
        if (on && glyphs) {
            h.add(ParticleTypes.PORTAL);
            h.add(ParticleTypes.REVERSE_PORTAL);
            h.add(ParticleTypes.ENCHANT);
        }
        if (on && splashes) {
            h.add(ParticleTypes.SPLASH);
        }
        hidden = h;
        noTilt = on && tilt;
        noWater = on && water;
        noWall = on && wall;
    }

    /** True when {@code entity}'s name tag is farther than the Name Tag Range, to its nearest edge, from the camera. */
    public static boolean nameTagTooFar(Entity entity) {
        if (nameSq == Double.MAX_VALUE || !SkyblockGate.allows()) {
            return false;
        }
        Vec3 cam = Minecraft.getInstance().getEntityRenderDispatcher().camera.position();
        boolean far = edgeSq(entity.getBoundingBox(), cam.x, cam.y, cam.z) > nameSq;
        if (far) {
            namesCulled++;
        }
        return far;
    }

    /** True when an armor stand is farther than the Armor Stand Range (edge distance from the camera): vanilla skips drawing it. */
    public static boolean standTooFar(Entity entity, double cx, double cy, double cz) {
        if (standSq == Double.MAX_VALUE || !(entity instanceof ArmorStand) || !SkyblockGate.allows()) {
            return false;
        }
        boolean far = edgeSq(entity.getBoundingBox(), cx, cy, cz) > standSq;
        if (far) {
            standsCulled++;
        }
        return far;
    }

    public static boolean hidesParticle(ParticleOptions options) {
        Set<Object> h = hidden;
        if (h.isEmpty() || !h.contains(options.getType()) || !SkyblockGate.allows()) {
            return false;
        }
        particlesHidden++;
        return true;
    }

    public static boolean noDamageTilt() {
        boolean r = noTilt && SkyblockGate.allows();
        if (r) {
            tiltsCanceled++;
        }
        return r;
    }

    public static boolean noUnderwaterTint() {
        boolean r = noWater && SkyblockGate.allows();
        if (r) {
            watersCanceled++;
        }
        return r;
    }

    public static boolean seeOutOfBlocks() {
        boolean r = noWall && SkyblockGate.allows();
        if (r) {
            wallsCanceled++;
        }
        return r;
    }

    /** Squared distance from a point to the nearest point of a box (0 inside it). */
    static double edgeSq(AABB b, double x, double y, double z) {
        double dx = Math.max(Math.max(b.minX - x, x - b.maxX), 0);
        double dy = Math.max(Math.max(b.minY - y, y - b.maxY), 0);
        double dz = Math.max(Math.max(b.minZ - z, z - b.maxZ), 0);
        return dx * dx + dy * dy + dz * dz;
    }
}
