package com.killer560.hub.util.aimbank;

/**
 * A smooth look offset applied as whole mouse counts: each frame sends {@code round(offset / dpc) - sent} counts on each
 * axis, so every step sits on the grid a real mouse leaves at his sensitivity (vanilla turns by
 * {@code counts * (s*0.6+0.2)^3 * 8 * 0.15} degrees) and the fraction carries to the next frame. The yaw is the start's
 * running yaw plus counts, never wrapped or clamped; pitch is kept within -90..90. Matches the reference player's Look.
 */
public final class CountLook {

    private double yaw0;
    private double pitch0;
    private double dpc = 1;
    private long cx;
    private long cy;
    private long sx;
    private long sy;

    /** A new turn from ({@code yaw}, {@code pitch}) at {@code dpc} degrees per count. */
    public void begin(double yaw, double pitch, double dpc) {
        yaw0 = yaw;
        pitch0 = pitch;
        this.dpc = dpc;
        cx = cy = sx = sy = 0;
    }

    /** Moves toward the offset (degrees from the start); {@link #stepX()} / {@link #stepY()} are this frame's counts. */
    public void to(double dyaw, double dpitch) {
        long nx = (long) Math.rint(dyaw / dpc);
        long ny = (long) Math.rint(dpitch / dpc);
        sx = nx - cx;
        sy = ny - cy;
        cx = nx;
        cy = ny;
    }

    public long stepX() { return sx; }

    public long stepY() { return sy; }

    public double startYaw() { return yaw0; }

    public double startPitch() { return pitch0; }

    public double dpc() { return dpc; }

    /** The running yaw: start plus the counts sent. */
    public double yaw() { return yaw0 + cx * dpc; }

    public double pitch() { return Math.max(-90.0, Math.min(90.0, pitch0 + cy * dpc)); }
}
