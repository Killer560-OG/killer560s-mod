package com.killer560.hub.pathfinding;

import net.minecraft.util.Mth;

/**
 * The 45 degree strafe of the automatic walks: the body turned 45 degrees off the way with forward and a side key held
 * carries him along the same line, the input 1.00 long against W's 0.98. Never on a jump tick (the sprint boost goes
 * along the body's yaw), and only a tick that, priced against walking straight from here on, arrives no later.
 */
public final class Strafe45 {

    private static final float ANGLE = 45f;
    private static final double GAIN = 1.0 / WalkPhysics.INPUT_SCALE;
    /** testkit: every walk goes the straight way. */
    public static volatile boolean offForTest;
    private static long ticks;

    private Strafe45() {
    }

    /** testkit: ticks a walk strafed, ever. */
    public static long ticks() { return ticks; }

    /** The body yaw for a strafe along {@code way}, on the side nearer to {@code body}. */
    private static float yaw(float body, float way) {
        return way + (Mth.wrapDegrees(body - way) < 0 ? -ANGLE : ANGLE);
    }

    /**
     * A {@link ShortWalk} tick on the ground whose straight key is forward: the yaw to strafe at, or
     * {@code way} when the strafe would arrive later.
     */
    static float walk(WalkPhysics.Model model, float body, float way, double wantX, double wantZ, double toGo,
                      boolean sprint) {
        int straight = WalkPhysics.chooseCombo(model, way, wantX, wantZ, sprint, 1);
        double[] along = WalkPhysics.keyDirection(1, 0, way);
        double speed = (model.vx * along[0] + model.vz * along[1]) / WalkPhysics.INPUT_SCALE;
        // Near the end a few hundredths farther can turn a coast into a brake and cost a tick, so only well short of it.
        double stride = model.walkAttr / (1 - model.friction * WalkPhysics.FRICTION_SCALE);
        if (offForTest || straight >> 1 != 1 || toGo < 3 * stride + 0.5
                || arrival(model, speed, toGo, GAIN, sprint) > arrival(model, speed, toGo, 1, sprint)) {
            return way;
        }
        ticks++;
        return yaw(body, way);
    }

    /**
     * Ticks until {@code d} blocks are walked straight and he is slow, this tick's push scaled by
     * {@code first}. Each tick is priced as the walk picks it and moved as the game does: forward keeps a sprint on.
     */
    private static int arrival(WalkPhysics.Model model, double v, double d, double first, boolean sprint) {
        WalkPhysics.Model m = new WalkPhysics.Model();
        m.walkAttr = model.walkAttr;
        m.friction = model.friction;
        m.inputScale = model.inputScale;
        m.onGround = true;
        double drag = m.friction * WalkPhysics.FRICTION_SCALE;
        boolean sprinting = model.sprinting;
        int last = 1;
        int t = 0;
        while (t < 200 && (Math.abs(d) >= ShortWalk.ARRIVED || Math.abs(v) >= 0.12)) {
            double want = Math.copySign(Math.max(0.05, WalkPhysics.speedToStopWithin(Math.abs(d), m.friction) + 0.04), d);
            m.vz = v;
            int chosen = WalkPhysics.chooseCombo(m, 0, 0, want, sprint && d > 1.5, last);
            if (chosen >> 1 == 0 && Math.abs(v) < 0.05 && d > ShortWalk.ARRIVED) {
                // As the walk does when a full press would overshoot: a crouched one.
                m.inputScale = model.sneakScale;
                sprinting = false;
                chosen = WalkPhysics.chooseCombo(m, 0, 0, want, false, last);
            }
            last = chosen >> 1;
            int[] key = WalkPhysics.KEYS[last];
            sprinting = key[0] > 0 && (sprinting || (chosen & 1) != 0);
            v += WalkPhysics.keyDirection(key[0], key[1], 0)[1] * m.push(sprinting) * (t == 0 ? first : 1);
            d -= v;
            v *= drag;
            t++;
            m.inputScale = model.inputScale;
        }
        return t;
    }
}
