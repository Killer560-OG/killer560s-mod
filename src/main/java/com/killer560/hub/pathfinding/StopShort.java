package com.killer560.hub.pathfinding;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * Stops a straight run on the ground between two marks and never past the far one, for a ledge he must not touch: with the
 * Autostep Talisman a full block is a step up, not a wall. Asked every tick, it looks ahead over whole key presses with the
 * game's own ground travel ({@link WalkPhysics}) and gives the first key of the quickest way in.
 */
public final class StopShort {

    public enum Key { SPRINT, WALK, NONE, BACK }

    private static final Key[] GO = Key.values();
    private static final Key[] STAY = {Key.NONE, Key.BACK, Key.WALK, Key.SPRINT};
    /** The latest arrival looked for, in ticks from now. */
    private static final int AHEAD = 7;

    private static int steeredTick = -2;

    private final double[] push;
    private final double drag;
    private final double far;
    private double near;
    private int hold;

    private StopShort(WalkPhysics.Model m, double facing, double near, double far) {
        double walk = m.push(false) * WalkPhysics.INPUT_SCALE * facing;
        push = new double[]{m.push(true) * WalkPhysics.INPUT_SCALE * facing, walk, 0, -walk};
        drag = m.friction * WalkPhysics.FRICTION_SCALE;
        this.near = near;
        this.far = far;
    }

    /**
     * @param ux   the run's direction, a unit vector with {@code uz}
     * @param near how far along it from him the marks lie, {@code far} the one he never passes
     * @param hold ticks he has to stay between them after the one he arrives in
     */
    public static Key key(LocalPlayer player, double ux, double uz, double near, double far, int hold) {
        steeredTick = player.tickCount;
        WalkPhysics.Model m = WalkPhysics.read(player);
        double yaw = Math.toRadians(player.getYRot());
        StopShort s = new StopShort(m, uz * Math.cos(yaw) - ux * Math.sin(yaw), near, far);
        double v = m.vx * ux + m.vz * uz;
        Key k = null;
        for (s.hold = near <= 0 ? hold : 0; k == null && s.hold > 0; s.hold--) {
            k = s.first(0, v, m.sprinting, 1, 0); // already there: the longest stay
        }
        s.hold = hold;
        for (int n = 1; k == null && n <= AHEAD; n++) {
            k = s.first(0, v, m.sprinting, 1, n);
        }
        if (k == null) {
            s.near = Double.NEGATIVE_INFINITY; // too far off, or no way in from here: the quickest key he can still stop after
            k = s.first(0, v, m.sprinting, 1, AHEAD);
        }
        return k == null ? Key.BACK : k;
    }

    /** It chose this tick's keys: no sprint but its own may start ({@link MoveHooks#driving}). */
    public static boolean drives() {
        LocalPlayer p = Minecraft.getInstance().player;
        int age = p == null ? -1 : p.tickCount - steeredTick;
        return age == 0 || age == 1; // the count goes up between the client tick's start and his own tick
    }

    /** The first key of a way in at tick {@code n} that stays {@link #hold} more; null for none. {@code x}, {@code v}: before tick {@code t}. */
    private Key first(double x, double v, boolean sprinting, int t, int n) {
        if (t > n + hold) {
            return Key.NONE;
        }
        if (t <= n && sprinted(x, v, n - t + 1) < near) {
            return null;
        }
        for (Key k : t > n ? STAY : GO) {
            if (k == Key.WALK && sprinting) {
                continue; // the sprint key let go with forward held does not end a sprint
            }
            double nv = v + push[k.ordinal()];
            double nx = x + nv;
            nv *= drag;
            // Once in, he must be able to let go of every key at any tick: the slide may not reach the far mark either.
            if (nx <= far && (t < n || nx >= near) && (t <= n || nx + nv / (1 - drag) <= far)
                    && first(nx, nv, k == Key.SPRINT, t + 1, n) != null) {
                return k;
            }
        }
        return null;
    }

    /** Where {@code ticks} more of sprinting would put him. */
    private double sprinted(double x, double v, int ticks) {
        for (int i = 0; i < ticks; i++) {
            v += push[0];
            x += v;
            v *= drag;
        }
        return x;
    }
}
