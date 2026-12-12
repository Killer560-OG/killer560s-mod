package com.killer560.hub.ap3;

/**
 * The movement model the route optimizer plans on: vanilla's horizontal step (the same one {@link Ap3AlignMath} and
 * {@link Ap3DiscretePlanner} use for an align) plus the vertical side, so a JUMP can be planned as well as a run.
 * No Minecraft types on purpose - the offline harness runs this exact code.
 * <p>
 * Read from 26.1.2: a jump sets {@code vy = 0.42} and, when sprinting, adds 0.2 horizontal push along the facing; the
 * air keeps 0.91 of your speed per tick where the ground keeps {@code friction * 0.91}, which is why a sprint jump
 * travels further than a run. Air input is a flat 0.02 (0.026 sprinting). Gravity is {@code vy = (vy - 0.08) * 0.98}
 * after the move.
 */
final class Ap3RouteMath {

    private Ap3RouteMath() {
    }

    /** {@code LivingEntity.getJumpPower}: the standing jump's upward velocity. */
    static final double JUMP_POWER = 0.42;
    /** {@code LivingEntity.jumpFromGround}: the extra horizontal push a SPRINTING jump gets, along the facing. */
    static final double SPRINT_JUMP_BOOST = 0.2;
    /** {@code LivingEntity.travel}: gravity per tick, applied before the drag. */
    static final double GRAVITY = 0.08;
    /** {@code LivingEntity.travel}: the vertical drag per tick. */
    static final double VERTICAL_DRAG = 0.98;
    /** {@code LivingEntity.travelInAir}: the horizontal multiplier with no block under you. */
    static final double AIR_DRAG = 0.91;

    /** Endless floor at y = 0: what {@link #topSpeed} and the harness's flat tests stand on. */
    static final Ap3RouteCollide.Shapes FLAT_GROUND = Ap3RouteCollide.flat(0.0);

    /** One tick of the route model on flat endless ground at y = 0. */
    static void step(RouteState s, Ap3DiscretePlanner.Action a, float yaw, boolean jump, Ap3DiscretePlanner.Model m) {
        step(s, a, yaw, jump, m, FLAT_GROUND);
    }

    /** As below, sprinting if the keys allow it. */
    static void step(RouteState s, Ap3DiscretePlanner.Action a, float yaw, boolean jump, Ap3DiscretePlanner.Model m,
                     Ap3RouteCollide.Shapes world) {
        step(s, a, yaw, jump, true, m, world);
    }

    /**
     * One tick of the route model, in place: vanilla's {@code aiStep} + {@code travelInAir} + {@code move}, with the
     * move itself handed to {@link Ap3RouteCollide} so the player's box is really swept against the world.
     * <p>
     * Speed and friction come from the onGround flag as it stands BEFORE the move (a jump tick still runs at ground
     * rates), and vertical velocity exists on the ground too (-0.0784 per standing tick), which is what makes a step
     * up possible.
     */
    static void step(RouteState s, Ap3DiscretePlanner.Action a, float yaw, boolean jump, boolean sprint,
                     Ap3DiscretePlanner.Model m, Ap3RouteCollide.Shapes world) {
        boolean still = Ap3AlignMath.horizontalZeroed(s.vx, s.vz);
        double vx = still ? 0.0 : s.vx;
        double vz = still ? 0.0 : s.vz;
        double vy = Math.abs(s.vy) < Ap3AlignMath.ZERO_VELOCITY ? 0.0 : s.vy;
        boolean onGround = s.onGround;
        // shouldStopRunSprinting does not read the sprint key: a sprint in progress continues until forward input,
        // crouch or a hard collision ends it, so `sprint` decides only whether a new sprint starts. To walk, the
        // route breaks the sprint first (a tick without forward, or a sneak tick). sprintBlocked sits outside
        // sprintKeyHeld because the stop check runs after the key re-arms the sprint on the same tick.
        boolean sprintNow = a.fw() > 0 && !s.sprintBlocked && !a.sneak() && !s.crouching
                && (s.sprinting || (sprint && m.sprintKeyHeld));
        float rad = yaw * Ap3AlignMath.DEG_TO_RAD;
        double cos = m.trig.cos(rad);
        double sin = m.trig.sin(rad);

        if (jump && onGround) {
            vy = JUMP_POWER;
            if (sprintNow) {
                vx += -sin * SPRINT_JUMP_BOOST;
                vz += cos * SPRINT_JUMP_BOOST;
            }
        }

        double inX = 0.0;
        double inZ = 0.0;
        if (!a.none()) {
            double eff = Ap3DiscretePlanner.effectiveLength(a, s.crouching, m.sneakMul);
            // Air input is flat 0.02 / 0.026 and does not scale with the movement-speed attribute.
            double speed = onGround ? groundSpeed(m, sprintNow)
                    : (sprintNow ? Ap3AlignMath.AIR_SPEED_SPRINTING : Ap3AlignMath.AIR_SPEED);
            double norm = Math.sqrt(a.fw() * a.fw() + a.st() * a.st());
            double ux = a.st() / norm;
            double uz = a.fw() / norm;
            double mag = speed * eff;
            inX = ux * cos - uz * sin;
            inZ = uz * cos + ux * sin;
            vx += mag * inX;
            vz += mag * inZ;
        }

        double height = s.crouching ? Ap3RouteCollide.CROUCH_HEIGHT : Ap3RouteCollide.HEIGHT;
        Ap3RouteCollide.Result r =
                Ap3RouteCollide.collide(s.x, s.y, s.z, height, vx, vy, vz, onGround, m.stepFor(s.crouching), world,
                        Ap3RouteCollide.scratch());
        s.x += r.dx;
        s.y += r.dy;
        s.z += r.dz;
        // A collided axis loses its velocity.
        if (r.hitX) {
            vx = 0.0;
        }
        if (r.hitZ) {
            vz = 0.0;
        }
        if (r.hitY) {
            vy = 0.0;
        }

        // Friction and gravity use the onGround flag from the start of the tick.
        double drag = onGround ? Ap3AlignMath.frictionMultiplier(m.blockFriction, true) : AIR_DRAG;
        s.vx = vx * drag;
        s.vz = vz * drag;
        s.vy = (vy - GRAVITY) * VERTICAL_DRAG;

        s.onGround = r.onGround;
        s.airTicks = r.onGround ? 0 : s.airTicks + 1;
        // A horizontal collision that is not minor drops the sprint; aiStep reads the flag next tick.
        s.hitWall = r.hitX || r.hitZ;
        s.grazeOff = s.hitWall ? collisionAngle(inX, inZ, r.dx, r.dz) - MINOR_COLLISION_ANGLE : Double.NaN;
        s.sprintBlocked = s.hitWall && !(s.grazeOff < 0.0);
        s.sprinting = sprintNow;
        s.crouching = a.sneak();
        s.yaw = yaw;
    }

    /**
     * {@code LocalPlayer.isHorizontalCollisionMinor}: minor (the sprint is kept) only when the actual move is within
     * 8 degrees of the direction the keys asked for.
     */
    static boolean isCollisionMinor(double inX, double inZ, double movedX, double movedZ) {
        return collisionAngle(inX, inZ, movedX, movedZ) < MINOR_COLLISION_ANGLE;
    }

    /** The angle between the asked and the actual move in radians; NaN when either is too short to have one. */
    static double collisionAngle(double inX, double inZ, double movedX, double movedZ) {
        double i2 = inX * inX + inZ * inZ;
        double m2 = movedX * movedX + movedZ * movedZ;
        if (i2 < 1.0E-5 || m2 < 1.0E-5) {
            return Double.NaN;
        }
        double dot = inX * movedX + inZ * movedZ;
        return Math.acos(Math.max(-1.0, Math.min(1.0, dot / Math.sqrt(i2 * m2))));
    }

    /** 8 degrees in radians, as the {@code LocalPlayer} constant reads. */
    static final double MINOR_COLLISION_ANGLE = 0.13962633907794952;

    /** Ground speed for these keys at the model's attribute, independent of the model's own onGround flag. */
    static double groundSpeed(Ap3DiscretePlanner.Model m, boolean sprinting) {
        double attr = sprinting ? m.baseSpeedAttr * Ap3AlignMath.SPRINT_MULTIPLIER : m.baseSpeedAttr;
        return Ap3AlignMath.groundSpeed((float) attr, m.blockFriction);
    }

    /** Position, velocity and the flags one tick of the route model needs. */
    static final class RouteState {
        double x, z, y;
        double vx, vz, vy;
        boolean onGround = true;
        boolean sprinting;
        /** Sneak lands a tick late: this is the PREVIOUS tick's sneak key. */
        boolean crouching;
        /** The last move hit something hard enough to cost the sprint, so this tick cannot sprint whatever is held. */
        boolean sprintBlocked;
        int airTicks;
        float yaw;
        /** The last move was stopped on a horizontal axis (a wall; a stair walked up is not one). */
        boolean hitWall;
        /** A wall hit's angle past the minor-collision line (negative: minor, the sprint is kept); NaN with no angle. */
        double grazeOff = Double.NaN;

        RouteState copy() {
            RouteState c = new RouteState();
            c.x = x;
            c.z = z;
            c.y = y;
            c.vx = vx;
            c.vz = vz;
            c.vy = vy;
            c.onGround = onGround;
            c.sprinting = sprinting;
            c.crouching = crouching;
            c.sprintBlocked = sprintBlocked;
            c.airTicks = airTicks;
            c.yaw = yaw;
            c.hitWall = hitWall;
            c.grazeOff = grazeOff;
            return c;
        }

        double speed() {
            return Math.sqrt(vx * vx + vz * vz);
        }
    }

    /** The fastest a player can keep moving in this model: the sprint-jump cycle's average, used as the A* bound. */
    static double topSpeed(Ap3DiscretePlanner.Model m, boolean allowJump) {
        double ground = groundTopSpeed(m);
        if (!allowJump) {
            return ground;
        }
        RouteState s = new RouteState();
        s.sprinting = true;
        s.vz = ground;
        Ap3DiscretePlanner.Action w = new Ap3DiscretePlanner.Action(1, 0, false);
        double best = ground;
        for (int cycle = 0; cycle < 8; cycle++) {
            double z0 = s.z;
            int ticks = 0;
            step(s, w, 0f, true, m);
            ticks++;
            while (!s.onGround && ticks < 40) {
                step(s, w, 0f, false, m);
                ticks++;
            }
            best = Math.max(best, (s.z - z0) / ticks);
        }
        return best;
    }

    /** Steady speed of a sprint on the ground. */
    static double groundTopSpeed(Ap3DiscretePlanner.Model m) {
        double a = groundSpeed(m, true) * Ap3AlignMath.INPUT_SCALE;
        double f = Ap3AlignMath.frictionMultiplier(m.blockFriction, true);
        return a * f / (1 - f);
    }
}
