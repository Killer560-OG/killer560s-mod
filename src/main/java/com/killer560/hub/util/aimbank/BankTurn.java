package com.killer560.hub.util.aimbank;

/**
 * One {@link TurnBank} path mapped onto a turn by (dyaw, dpitch) degrees: scaled to the wanted amplitude and rotated by
 * the small remainder between the wanted direction and the path's own. {@link #at} gives the smooth look offset at a
 * time by blending the two nearest samples. Reused from turn to turn: {@link #load} decodes into the same arrays, and
 * nothing here allocates after construction. Matches the reference player (aimmodel-1127 eval/b4_player.py, Turn.pos).
 */
public final class BankTurn {

    /** Below this speed (degrees a second) past its peak, a turn may hand over to a new one (retarget rule A). */
    public static final double SETTLED_DEG_PER_S = 30.0;

    private final double[] yaw;
    private final double[] pitch;
    private int n;
    private int grid;
    private double duration;
    private int peak;
    private double outYaw;
    private double outPitch;

    public BankTurn(int capacity) {
        yaw = new double[capacity];
        pitch = new double[capacity];
    }

    /** Fits {@code bank}'s path {@code i} to this turn. False if the path is longer than this turn's arrays. */
    public boolean load(TurnBank bank, int i, double dyaw, double dpitch) {
        if (bank.samples(i) > yaw.length) {
            return false;
        }
        n = bank.decode(i, yaw, pitch); // x / y, original frame, for now
        grid = bank.gridMs();
        double s = Math.hypot(dyaw, dpitch) / bank.amplitude(i);
        double a = Math.toRadians(Math.toDegrees(Math.atan2(-dpitch, dyaw)) - bank.direction(i));
        double c = Math.cos(a);
        double sn = Math.sin(a);
        double best = -1;
        peak = 0;
        for (int k = 0; k < n; k++) {
            double px = yaw[k];
            double py = pitch[k];
            yaw[k] = (px * c + py * -sn) * s;      // rotated, scaled x = yaw delta
            pitch[k] = -((px * sn + py * c) * s);   // y is up: pitch delta = -y
            if (k > 0) {
                double step = Math.hypot(yaw[k] - yaw[k - 1], pitch[k] - pitch[k - 1]);
                if (step > best) {
                    best = step;
                    peak = k;
                }
            }
        }
        duration = (n - 1) * (double) grid;
        return true;
    }

    /** The path's length, ms (it ends settled near the target). */
    public double duration() { return duration; }

    /** Sets {@link #yaw()} / {@link #pitch()} to the offset at {@code ms} from the turn's start. */
    public void at(double ms) {
        double t = Math.min(Math.max(ms, 0), duration);
        if (n <= 1) {
            outYaw = n == 1 ? yaw[0] : 0;
            outPitch = n == 1 ? pitch[0] : 0;
            return;
        }
        int k = Math.min((int) Math.floor(t / grid), n - 2);
        double f = (t - k * (double) grid) / grid;
        outYaw = yaw[k] * (1 - f) + yaw[k + 1] * f;
        outPitch = pitch[k] * (1 - f) + pitch[k + 1] * f;
    }

    public double yaw() { return outYaw; }

    public double pitch() { return outPitch; }

    /** Speed of the path at {@code ms}, degrees a second (0 once it has ended). */
    public double speedAt(double ms) {
        if (n <= 1 || ms >= duration) {
            return 0;
        }
        int k = Math.min((int) Math.floor(Math.max(ms, 0) / grid), n - 2);
        return Math.hypot(yaw[k + 1] - yaw[k], pitch[k + 1] - pitch[k]) * 1000.0 / grid;
    }

    /** Retarget rule A: past its peak speed and slower than {@link #SETTLED_DEG_PER_S}, or ended. */
    public boolean settled(double ms) {
        return ms >= duration || (ms >= peak * (double) grid && speedAt(ms) < SETTLED_DEG_PER_S);
    }
}
