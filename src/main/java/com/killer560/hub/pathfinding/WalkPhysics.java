package com.killer560.hub.pathfinding;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

/**
 * The walker's model of what the game does with a key press, read off the player each tick. Vanilla travel with the
 * same constants as {@code ap3/Ap3AlignMath}: it predicts the next move's push, then the slide with no keys.
 */
final class WalkPhysics {

    static final double INPUT_SCALE = 0.98;
    static final double GROUND_CONSTANT = 0.21600002;
    static final double FRICTION_SCALE = 0.91;
    static final double AIR_SPEED = 0.02;
    static final double AIR_SPEED_SPRINTING = 0.025999999;
    static final double SPRINT_MULTIPLIER = 1.3;

    /** The eight key combinations plus "nothing": {forward, strafe} with left = +1, as {@code moveVector} has it. */
    static final int[][] KEYS = {{0, 0}, {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}};

    /** What the game will do, read now. */
    static final class Model {
        /** MOVEMENT_SPEED without the sprint modifier. */
        double walkAttr;
        double friction;
        boolean onGround;
        double vx;
        double vy;
        double vz;
        double jumpVelocity;
        boolean sprinting;
        /** Scale on the input vector: 1, or SNEAKING_SPEED (0.3) while crouching ({@code LocalPlayer.modifyInput}). */
        double inputScale = 1.0;
        /** SNEAKING_SPEED, read once (the walker sets {@link #inputScale} to it on a tick it crouches). */
        double sneakScale = 0.3;

        /** The ground (or air) push of one tick with a full key, sprinting or not. */
        double push(boolean sprint) {
            if (onGround) {
                double attr = sprint ? walkAttr * SPRINT_MULTIPLIER : walkAttr;
                return attr * (GROUND_CONSTANT / (friction * friction * friction)) * inputScale;
            }
            return (sprint ? AIR_SPEED_SPRINTING : AIR_SPEED) * inputScale;
        }

        double speed() { return Math.sqrt(vx * vx + vz * vz); }
    }

    private WalkPhysics() {
    }

    static Model read(LocalPlayer player) {
        Model m = new Model();
        double attr = player.getAttributeValue(Attributes.MOVEMENT_SPEED);
        m.sprinting = player.isSprinting();
        m.walkAttr = m.sprinting ? attr / SPRINT_MULTIPLIER : attr;
        m.friction = blockFriction(player);
        m.onGround = player.onGround();
        Vec3 v = player.getDeltaMovement();
        m.vx = v.x;
        m.vy = v.y;
        m.vz = v.z;
        m.jumpVelocity = WalkTerrain.jumpVelocity(player);
        try {
            m.sneakScale = player.getAttributeValue(Attributes.SNEAKING_SPEED);
        } catch (Throwable t) {
            m.sneakScale = 0.3;
        }
        m.inputScale = player.isMovingSlowly() ? m.sneakScale : 1.0;
        return m;
    }


    static final double GRAVITY = 0.08;
    static final double DRAG_Y = 0.98;

    /** Client ticks until feet at {@code y} moving up {@code vy} come down through {@code landY}; the negated ticks to the top if never reached. Bounded at 80. */
    static int ticksToLand(double y, double vy, double landY) {
        double h = y;
        double v = vy;
        boolean above = h >= landY - 1.0e-4;
        for (int t = 1; t <= 80; t++) {
            double next = h + v;
            if (above && next <= landY + 1.0e-4 && v <= 0) return t;
            h = next;
            if (h >= landY - 1.0e-4) {
                above = true;
            }
            v = (v - GRAVITY) * DRAG_Y;
            if (!above && v <= 0) {
                return -t;
            }
        }
        return 80;
    }

    /** The highest the feet get above the take-off for a jump of initial speed {@code v0} (no ceiling). */
    static double apex(double v0) {
        double v = v0;
        double h = 0;
        for (int i = 0; i < 80 && v > 0; i++) {
            h += v;
            v = (v - GRAVITY) * DRAG_Y;
        }
        return h;
    }

    static double blockFriction(LocalPlayer player) {
        try {
            return player.level().getBlockState(player.getBlockPosBelowThatAffectsMyMovement()).getBlock().getFriction();
        } catch (Throwable t) {
            return 0.6;
        }
    }

    /** The world direction a key combination pushes (unit length x0.98 or zero) for body yaw {@code yawDeg}. */
    static double[] keyDirection(int forward, int strafe, float yawDeg) {
        double len = Math.sqrt(forward * forward + strafe * strafe);
        if (len == 0) return new double[]{0, 0};
        double f = forward / len * INPUT_SCALE;
        double s = strafe / len * INPUT_SCALE;
        double rad = Math.toRadians(yawDeg);
        double sin = Math.sin(rad);
        double cos = Math.cos(rad);
        return new double[]{s * cos - f * sin, f * cos + s * sin};
    }

    /** The key combination (index into {@link #KEYS} shifted left one bit, bit 0 = sprint) whose move comes closest to {@code (wantX, wantZ)}; {@code lastCombo} is held a little so keys do not flutter. */
    static int chooseCombo(Model model, float bodyYaw, double wantX, double wantZ, boolean sprintOk, int lastCombo) {
        int bestCombo = 0;
        boolean bestSprint = false;
        double bestScore = Double.MAX_VALUE;
        double wantLen = Math.sqrt(wantX * wantX + wantZ * wantZ);
        for (int c = 0; c < KEYS.length; c++) {
            int fw = KEYS[c][0];
            int st = KEYS[c][1];
            for (int s = 0; s < 2; s++) {
                boolean sprint = s == 1;
                if (sprint && (!sprintOk || fw <= 0)) continue;
                double[] dir = keyDirection(fw, st, bodyYaw);
                double push = model.push(sprint);
                double mx = model.vx + dir[0] * push;
                double mz = model.vz + dir[1] * push;
                double ex = mx - wantX;
                double ez = mz - wantZ;
                double score = ex * ex + ez * ez;
                // Faster than wanted costs more than slower: a tie decided the wrong way slid him past the soul.
                if (wantLen > 1.0e-6 && (mx * wantX + mz * wantZ) / wantLen > wantLen) {
                    score *= 3.0;
                }
                if (c != lastCombo) {
                    score += 0.0004;
                }
                if (fw != 1) {
                    score += 0.00005;
                }
                if (score < bestScore) {
                    bestScore = score;
                    bestCombo = c;
                    bestSprint = sprint;
                }
            }
        }
        return bestCombo << 1 | (bestSprint ? 1 : 0);
    }

    /** The fastest move (blocks this tick) from which he still stops within {@code distance}: the move plus its slide. */
    static double speedToStopWithin(double distance, double friction) {
        double k = friction * FRICTION_SCALE;
        return Math.max(0.0, distance) * (1.0 - k);
    }
}
