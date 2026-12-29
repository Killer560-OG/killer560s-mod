package com.killer560.hub.autopuzzles;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A human-looking turn toward a target rotation for Auto Boulder, one tick at a time: it eases (a random 0.45-0.65 of
 * what is left per target), one approach in five overshoots slightly, and every step is capped and a whole number of
 * mouse counts at his sensitivity, like a real client's deltas. Yaw is his running yaw plus a wrapped delta (never
 * wrapped itself); pitch stays within -90..90.
 */
final class HumanLook {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-autopuzzles");
    private static final float YAW_CAP = 28f;
    private static final float PITCH_CAP = 14f;

    private Object target = null;
    private float k = 0.55f;
    private float overYaw = 0f;
    private float overPitch = 0f;

    /** Starts a new approach when {@code key} (what is being looked at) changes; the same key keeps the current one. */
    void begin(Object key) {
        if (Objects.equals(key, target)) {
            return;
        }
        target = key;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        k = 0.45f + 0.2f * r.nextFloat();
        if (r.nextFloat() < 0.2f) {
            overYaw = (r.nextFloat() * 2f - 1f) * 1.6f;
            overPitch = (r.nextFloat() * 2f - 1f) * 1.0f;
        } else {
            overYaw = 0f;
            overPitch = 0f;
        }
        if (LOGGER.isDebugEnabled()) {
            LOGGER.debug("[AutoPuzzles] HumanLook: new approach to {} - ease {} overshoot {}/{}", key,
                    String.format(java.util.Locale.ROOT, "%.2f", k),
                    String.format(java.util.Locale.ROOT, "%.2f", overYaw),
                    String.format(java.util.Locale.ROOT, "%.2f", overPitch));
        }
    }

    /** @return {yaw, pitch} one tick on from (yaw, pitch) toward (targetYaw, targetPitch) */
    float[] step(Minecraft client, float yaw, float pitch, float targetYaw, float targetPitch) {
        float dy = Mth.wrapDegrees(targetYaw + overYaw - yaw);
        float dp = Mth.clamp(targetPitch + overPitch, -90f, 90f) - pitch;
        overYaw *= 0.35f;
        overPitch *= 0.35f;
        double gcd = gcd(client);
        double sy = quantize(ease(dy, k, YAW_CAP, 1.0f), gcd);
        double sp = quantize(ease(dp, k * 0.85f, PITCH_CAP, 0.6f), gcd);
        if (Math.abs(dy) > 4f) {
            sy += gcd * (ThreadLocalRandom.current().nextInt(3) - 1);
        }
        return new float[]{(float) (yaw + sy), Mth.clamp((float) (pitch + sp), -90f, 90f)};
    }

    /**
     * boulderline-1202: one tick on toward the target at the turn cap with no easing and no jitter, so a run's yaw reaches the
     * line in the fewest ticks and exactly (to one mouse count), instead of creeping in on it. {@code whole}: all of the turn,
     * for a body whose camera is held.
     */
    float[] stepStraight(Minecraft client, float yaw, float pitch, float targetYaw, float targetPitch, boolean whole) {
        float dy = Mth.wrapDegrees(targetYaw - yaw);
        float dp = Mth.clamp(targetPitch, -90f, 90f) - pitch;
        double gcd = gcd(client);
        double sy = quantize(whole ? dy : Math.copySign(Math.min(Math.abs(dy), YAW_CAP), dy), gcd);
        double sp = quantize(whole ? dp : ease(dp, k * 0.85f, PITCH_CAP, 0.6f), gcd);
        return new float[]{(float) (yaw + sy), Mth.clamp((float) (pitch + sp), -90f, 90f)};
    }

    /** Fraction {@code k} of what is left, at least {@code min} (so it arrives), at most {@code cap}. */
    private static float ease(float d, float k, float cap, float min) {
        float a = Math.abs(d);
        if (a < 1e-3f) {
            return 0f;
        }
        float s = Math.max(Math.min(a, min), a * k);
        return Math.copySign(Math.min(s, cap), d);
    }

    private static double quantize(double step, double gcd) {
        return Math.round(step / gcd) * gcd;
    }

    /** Degrees per mouse count at his sensitivity. */
    static double gcd(Minecraft client) {
        double s = 0.5;
        try {
            s = client.options.sensitivity().get();
        } catch (RuntimeException ignored) {
            // keep the default
        }
        double f = s * 0.6 + 0.2;
        return f * f * f * 8.0 * 0.15;
    }
}
