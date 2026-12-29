package com.killer560.hub.privacy;

import com.killer560.hub.BuildVariant;
import net.minecraft.client.Minecraft;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Fingerprint Scramble's look part (cheat build): a server reads your sensitivity from the common step of your mouse
 * turns. Each session picks a random fake sensitivity whose step is 30-80% of yours, and every mouse turn is rounded to the fake step
 * with the remainder carried, so the look stays within one fake step of where the mouse put it and the turns' common
 * step reads the fake sensitivity. Units are {@code Entity.turn}'s (degrees / 0.15).
 */
public final class LookDither {

    /** The fake sensitivity, 0..1 like the option; below 0 until a session picks one. */
    private static double fake = -1;
    private static double carryYaw;
    private static double carryPitch;
    /** True while ViewAim's eased turn runs: the only RouteRotation turns that are rounded. */
    public static boolean humanizing;
    /** Remainders of {@link #humanized} turns, in degrees. */
    private static double hCarryYaw;
    private static double hCarryPitch;
    /** The fake step of the current turn. */
    private static double g = 1;

    private LookDither() {
    }

    static void newSession() {
        fake = -1;
        carryYaw = 0;
        carryPitch = 0;
        hCarryYaw = 0;
        hCarryPitch = 0;
    }

    /** Degrees of one mouse count as his turns show it: the fake step while Fingerprint Scramble is on, else his own. */
    public static double count() {
        Minecraft mc = Minecraft.getInstance();
        return (pickStep(mc) ? g : step(mc.options.sensitivity().get())) * 0.15;
    }

    /** Vanilla's turn per mouse count at sensitivity {@code s}. */
    static double step(double s) {
        double f = s * 0.6 + 0.2;
        return f * f * f * 8.0;
    }

    /** True when this mouse turn is to be rounded (then call {@link #yaw} and {@link #pitch}). Render thread. */
    public static boolean on() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && !mc.options.smoothCamera && !mc.player.isScoping() && pickStep(mc);
    }

    /** Picks the session's fake step; true when it applies (cheat build, Fingerprint on, fake finer than the real one). */
    private static boolean pickStep(Minecraft mc) {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED || !Fingerprint.active()) {
            return false;
        }
        double real = mc.options.sensitivity().get();
        if (fake < 0) {
            // a slider value (0.5% steps) whose step is 30-80% of his: a much finer one leaves every turn within a
            // GCD tolerance of his own step, so his sensitivity would still read; a whole-number ratio (his step two or
            // three fake steps) would leave every turn unchanged
            double realStep = step(real);
            for (int i = 0; i < 16; i++) {
                double want = realStep * ThreadLocalRandom.current().nextDouble(0.3, 0.8);
                fake = Math.max(0, Math.floor((Math.cbrt(want / 8.0) - 0.2) / 0.6 * 200) / 200);
                double k = realStep / step(fake);
                if (Math.abs(k - Math.rint(k)) >= 0.2) {
                    break;
                }
            }
        }
        if (fake >= real) {
            return false;
        }
        g = step(fake);
        return true;
    }

    /**
     * A humanized own turn (Simon Says' Rotate mode, the eased ViewAim turns) from {@code cur} to {@code want}, each
     * axis rounded to the fake step with the remainder carried; unchanged when Fingerprint Scramble is off. Never
     * applied to No Rotate or snap turns. Yaw stays a delta on the running value (never wrapped); pitch is clamped.
     */
    public static float[] humanized(float curYaw, float curPitch, float wantYaw, float wantPitch) {
        if (!pickStep(Minecraft.getInstance())) {
            return new float[] {wantYaw, wantPitch};
        }
        double s = step(fake) * 0.15;
        double dy = wantYaw - curYaw + hCarryYaw;
        double dp = wantPitch - curPitch + hCarryPitch;
        double oy = Math.rint(dy / s) * s;
        double op = Math.rint(dp / s) * s;
        hCarryYaw = dy - oy;
        hCarryPitch = dp - op;
        return new float[] {(float) (curYaw + oy), (float) Math.max(-90, Math.min(90, curPitch + op))};
    }

    public static double yaw(double d) {
        if (d == 0) {
            return 0;
        }
        double want = d + carryYaw;
        double out = Math.rint(want / g) * g;
        carryYaw = want - out;
        return out;
    }

    public static double pitch(double d) {
        if (d == 0) {
            return 0;
        }
        double want = d + carryPitch;
        double out = Math.rint(want / g) * g;
        carryPitch = want - out;
        return out;
    }

    /** Test hook: this session's fake sensitivity (below 0 before the first turn). */
    public static double fakeSensitivity() {
        return fake;
    }
}
