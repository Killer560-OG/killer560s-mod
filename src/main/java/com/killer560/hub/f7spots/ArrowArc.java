package com.killer560.hub.f7spots;

import net.minecraft.world.phys.Vec3;

/**
 * Vanilla arrow flight for a full-charge bow (3 blocks a tick, starting 0.1 under the eye): each tick moves, then multiplies
 * by the air drag 0.99, then takes gravity 0.05, the order {@code AbstractArrow.tick} uses. {@link #lowArc} finds the flatter
 * of the two pitches that meet a target.
 */
public final class ArrowArc {

    public static final double SPEED = 3.0, DRAG = 0.99, GRAVITY = 0.05, LAUNCH_DROP = 0.1;
    private static final int MAX_TICKS = 200;

    private ArrowArc() {
    }

    /** Yaw toward the target in Minecraft's convention (0 = +Z, -90 = +X). */
    public static double yawTo(Vec3 from, Vec3 to) {
        return Math.toDegrees(Math.atan2(-(to.x - from.x), to.z - from.z));
    }

    /** The unit look vector of a yaw and pitch. */
    public static Vec3 look(double yaw, double pitch) {
        double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
        return new Vec3(-Math.sin(y) * Math.cos(p), -Math.sin(p), Math.cos(y) * Math.cos(p));
    }

    /**
     * Height above (positive) or below the target where the flight crosses its horizontal distance, with the tick it crosses
     * in {@code [1]}; {@code [0]} is NaN when it never gets that far.
     */
    static double[] missAt(Vec3 eye, Vec3 target, double yaw, double pitch) {
        double hd = Math.hypot(target.x - eye.x, target.z - eye.z);
        Vec3 v = look(yaw, pitch).scale(SPEED);
        double h = 0, y = eye.y - LAUNCH_DROP, vh = Math.hypot(v.x, v.z), vy = v.y;
        for (int t = 1; t <= MAX_TICKS; t++) {
            double nh = h + vh, ny = y + vy;
            if (nh >= hd) {
                double f = (hd - h) / vh;
                return new double[]{y + f * (ny - y) - target.y, t - 1 + f};
            }
            h = nh;
            y = ny;
            vh *= DRAG;
            vy = vy * DRAG - GRAVITY;
        }
        return new double[]{Double.NaN, Double.NaN};
    }

    /** {yaw, pitch, flight ticks} of the low arc from {@code eye} to {@code target}, or null when it is out of reach. */
    public static double[] lowArc(Vec3 eye, Vec3 target) {
        double yaw = yawTo(eye, target);
        double up = -45, down = 89;
        double[] m = missAt(eye, target, yaw, up);
        if (Double.isNaN(m[0]) || m[0] < 0) {
            return null;
        }
        for (int i = 0; i < 60; i++) {
            double mid = (up + down) / 2;
            m = missAt(eye, target, yaw, mid);
            if (!Double.isNaN(m[0]) && m[0] > 0) {
                up = mid;
            } else {
                down = mid;
            }
        }
        double pitch = (up + down) / 2;
        return new double[]{yaw, pitch, missAt(eye, target, yaw, pitch)[1]};
    }

    /** {yaw, pitch, distance} of a straight line (a Mage beam). */
    public static double[] straight(Vec3 eye, Vec3 target) {
        Vec3 d = target.subtract(eye);
        double len = d.length();
        return new double[]{yawTo(eye, target), -Math.toDegrees(Math.asin(d.y / len)), len};
    }
}
