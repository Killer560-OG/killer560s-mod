package com.killer560.hub.ap3;

/**
 * The arithmetic of an exact, input-only align: vanilla's horizontal movement step, and its inverse. No Minecraft
 * types on purpose, so the offline harness ({@code wave/AlignSim.java}) runs THIS code against a copy of the vanilla
 * step and the numbers it prints are the numbers the game gets.
 * <p>
 * Constants and operation order come from the 26.1.2 bytecode: aiStep zeroes small velocity axes; modifyInput scales
 * the move vector by 0.98 and applies the square mapping; travelInAir picks the speed from block friction (ground) or
 * the flying speed (air); getInputVector rotates the input by the yaw; move adds the velocity to the position; the
 * tail multiplies the horizontal velocity by {@code friction * 0.91}.
 * <p>
 * {@link #solveDelta} picks the world velocity change that lands on the target this tick when one press can do it;
 * {@link #moveVectorFor} turns that into the exact {@code moveVector} the pipeline maps back to it. Everything is
 * re-solved every tick from the measured position and velocity.
 */
final class Ap3AlignMath {

    /** {@code LivingEntity.aiStep}: a delta-movement axis below this is zeroed before travel. */
    static final double ZERO_VELOCITY = 0.003;
    /** {@code LocalPlayer.modifyInput}. */
    static final float INPUT_SCALE = 0.98f;
    /** {@code LivingEntity.getFrictionInfluencedSpeed}. */
    static final float GROUND_SPEED_CONSTANT = 0.21600002f;
    /** {@code LivingEntity.travelInAir}: block friction x this = the per-tick horizontal velocity multiplier. */
    static final float FRICTION_SCALE = 0.91f;
    /** {@code Entity.getInputVector}: an input this short (squared) is ignored entirely. */
    static final double INPUT_IGNORED_SQR = 1.0E-7;
    /** {@code Entity.getInputVector}: degrees to radians as the game does it (float). */
    static final float DEG_TO_RAD = 0.017453292f;
    /** {@code Player.getFlyingSpeed} while not creative-flying: 0.02, x1.3 sprinting (0.026). */
    static final double AIR_SPEED = 0.02;
    static final double AIR_SPEED_SPRINTING = 0.025999999;
    /** {@code LivingEntity.SPEED_MODIFIER_SPRINTING}: +30% MULTIPLY_TOTAL on movement speed. */
    static final double SPRINT_MULTIPLIER = 1.3;
    /** The longest effective input a single straight key press gives ({@code 1 * 0.98}); never exceeded. */
    static final double FULL_PRESS = INPUT_SCALE;

    private Ap3AlignMath() {
    }

    /** The velocity the game uses next tick for a NON-player entity (zeroed per axis). */
    static double zeroSmall(double v) {
        return Math.abs(v) < ZERO_VELOCITY ? 0.0 : v;
    }

    /** Players are zeroed only when the whole horizontal LENGTH is under 0.003; one axis never stops while the other slides. */
    static boolean horizontalZeroed(double vx, double vz) {
        return vx * vx + vz * vz < ZERO_VELOCITY * ZERO_VELOCITY;
    }

    /** {@code getFrictionInfluencedSpeed} on the ground, in the game's float arithmetic. */
    static float groundSpeed(float movementSpeed, float blockFriction) {
        return movementSpeed * (GROUND_SPEED_CONSTANT / (blockFriction * blockFriction * blockFriction));
    }

    /** The per-tick horizontal velocity multiplier after the move ({@code f * 0.91f}, float, as the game multiplies). */
    static float frictionMultiplier(float blockFriction, boolean onGround) {
        return (onGround ? blockFriction : 1.0f) * FRICTION_SCALE;
    }

    /**
     * The world velocity change to ask for this tick: {@code e - v0eff} (landing on the target {@code e} away) when it
     * fits inside one full press ({@code |dv| <= maxDelta}), else the full press in its direction. With {@code e ~ 0}
     * it is the brake that cancels the residual.
     * @return {dvx, dvz}
     */
    static double[] solveDelta(double ex, double ez, double v0x, double v0z, double maxDelta) {
        double dvx = ex - v0x;
        double dvz = ez - v0z;
        double need = Math.sqrt(dvx * dvx + dvz * dvz);
        if (need > maxDelta && need > 0) {
            double k = maxDelta / need;
            dvx *= k;
            dvz *= k;
        }
        return new double[]{dvx, dvz};
    }

    /**
     * The {@code moveVector} (x = strafe, left positive; y = forward) whose journey through {@code modifyInput} and
     * {@code getInputVector} at speed {@code speed} and camera {@code (cos, sin)} produces exactly the world velocity
     * change {@code (dvx, dvz)}: the inverse of the pipeline in the class doc. The effective input is capped at
     * {@link #FULL_PRESS}; one the game would ignore ({@code |u|^2 < 1e-7}) returns zero.
     * @return {moveX, moveY} as the floats the mixin installs
     */
    static float[] moveVectorFor(double dvx, double dvz, double speed, float cos, float sin) {
        return moveVectorFor(dvx, dvz, speed, cos, sin, 1.0);
    }

    /** As above, when the pipeline will also multiply the input by {@code inputMul} (the sneak multiplier while
     *  crouching): the vector is pre-divided so the effective input comes out the same. */
    static float[] moveVectorFor(double dvx, double dvz, double speed, float cos, float sin, double inputMul) {
        if (speed <= 0 || inputMul <= 0) {
            return new float[]{0f, 0f};
        }
        double c = cos;
        double s = sin;
        double norm = c * c + s * s;
        double ux = (dvx * c + dvz * s) / norm / speed;
        double uz = (dvz * c - dvx * s) / norm / speed;
        double len = Math.sqrt(ux * ux + uz * uz);
        if (len * len < INPUT_IGNORED_SQR) {
            return new float[]{0f, 0f};
        }
        // A straight key is worth 0.98 but vanilla's square mapping makes a diagonal worth a full 1.0, so the cap
        // must not clamp everything to 0.98 (see effectiveLength()).
        double cap = Math.min(1.0, FULL_PRESS / Math.max(Math.abs(ux), Math.abs(uz)) * len);
        if (len > cap) {
            ux *= cap / len;
            uz *= cap / len;
            len = cap;
        }
        double ax = Math.abs(ux) / len;
        double az = Math.abs(uz) / len;
        double magnitude = len * Math.max(ax, az) / INPUT_SCALE / inputMul;
        return new float[]{(float) (ux / len * magnitude), (float) (uz / len * magnitude)};
    }

}
