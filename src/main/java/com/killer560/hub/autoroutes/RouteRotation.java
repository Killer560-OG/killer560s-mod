package com.killer560.hub.autoroutes;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * Human-looking camera controller for Auto Routes, modeled on {@code simonsays/SimonSaysFeature}'s Rotate Mode
 * (smoothing, decaying overshoot, arc, feint toward the NEXT target, per-FRAME updates scaled by elapsed time).
 * <p>
 * <b>Rotation 360 rule:</b> it only writes {@code current + Mth.wrapDegrees(target - current) * step}; the live yaw
 * is never wrapped or assigned. Pitch gets the game's +-90 clamp.
 * <p>
 * {@link #beginApproach} rolls a humanized turn; {@link #follow} eases toward a moving target without randomness.
 */
public final class RouteRotation {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-autoroutes");

    /** The tick the log lines carry; Auto Routes puts its own clock here, so a jar without it still counts. */
    static java.util.function.IntSupplier clock = () -> (int) com.killer560.hub.util.ActionGate.currentTick();
    /** Whether this approach's landing (settled within 1 degree) was already logged. */
    private static boolean settleLogged;
    private static float lastBeginYaw = Float.NaN;
    private static float lastBeginPitch = Float.NaN;
    private static int lastBeginTick = Integer.MIN_VALUE / 2;

    private static boolean active;
    /** Latched in {@link #frame()} the moment the live rotation differs from what was last written. */
    private static boolean userMoved;
    private static boolean humanized;
    private static float targetYaw;
    private static float targetPitch;
    private static float smoothing = 0.5f;
    private static float overshootYaw;
    private static float overshootPitch;
    private static boolean curve;
    private static float curveSign = 1f;
    private static float feintYaw;
    private static float feintPitch;
    private static float elapsedTicks;
    private static long lastFrameNanos;
    private static float lastAppliedYaw = Float.NaN;
    private static float lastAppliedPitch = Float.NaN;

    private RouteRotation() {
    }

    /**
     * Rolls a fresh humanized approach to a real-world look direction: 0.45-0.65 smoothing, 20% overshoot, 20% arc,
     * and (with a next node) a 30% feint most of the way toward it first.
     */
    public static void beginApproach(float yaw, float pitch, boolean hasNext, float nextYaw, float nextPitch) {
        active = true;
        humanized = true;
        targetYaw = yaw;
        targetPitch = pitch;
        elapsedTicks = 0f;
        smoothing = 0.45f + (float) (Math.random() * 0.20);
        if (Math.random() < 0.2) {
            overshootYaw = (float) ((Math.random() * 2 - 1) * 1.0);
            overshootPitch = (float) ((Math.random() * 2 - 1) * 0.8);
        } else {
            overshootYaw = 0f;
            overshootPitch = 0f;
        }
        curve = Math.random() < 0.2;
        curveSign = Math.random() < 0.5 ? 1f : -1f;
        feintYaw = 0f;
        feintPitch = 0f;
        if (hasNext && Math.random() < 0.3) {
            feintYaw = Mth.wrapDegrees(nextYaw - yaw) * 0.85f;
            feintPitch = Mth.wrapDegrees(nextPitch - pitch) * 0.85f;
        }
        // Callers re-issue the same approach every tick once settled: log the same target once per 20 ticks.
        int nowTick = clock.getAsInt();
        boolean sameTarget = Math.abs(Mth.wrapDegrees(yaw - lastBeginYaw)) < 0.5f && Math.abs(pitch - lastBeginPitch) < 0.5f;
        if (sameTarget && nowTick - lastBeginTick < 20) {
            return;
        }
        lastBeginYaw = yaw;
        lastBeginPitch = pitch;
        lastBeginTick = nowTick;
        settleLogged = false;
        LocalPlayer p = Minecraft.getInstance().player;
        LOGGER.info("[RouteRotation] approach start: target yaw {} pitch {} from yaw {} pitch {}, smoothing {}, overshoot {},"
                        + " curve {}, feint {}, tick {}", Float.toString(yaw), Float.toString(pitch),
                p == null ? "?" : Float.toString(p.getYRot()), p == null ? "?" : Float.toString(p.getXRot()),
                String.format(java.util.Locale.ROOT, "%.2f", smoothing), overshootYaw != 0f || overshootPitch != 0f,
                curve, feintYaw != 0f || feintPitch != 0f, clock.getAsInt());
    }

    /** Continuous ease toward a (possibly moving) target with no rolled randomness - SimonSays' pre-drift. */
    public static void follow(float yaw, float pitch) {
        if (!active || humanized) {
            LOGGER.info("[RouteRotation] follow start: target yaw {} pitch {} ({}), tick {}", Float.toString(yaw),
                    Float.toString(pitch), active ? "replacing a humanized approach" : "from idle", clock.getAsInt());
            settleLogged = false;
            overshootYaw = 0f;
            overshootPitch = 0f;
            curve = false;
            feintYaw = 0f;
            feintPitch = 0f;
            smoothing = 0.5f;
            elapsedTicks = 0f;
        }
        active = true;
        humanized = false;
        targetYaw = yaw;
        targetPitch = pitch;
    }

    public static void clear() {
        if (active) {
            LOGGER.info("[RouteRotation] released: {} toward yaw {} pitch {}, error {} deg, settled={}, user moved={},"
                            + " {} tick(s) in, tick {}", humanized ? "approach" : "follow", Float.toString(targetYaw),
                    Float.toString(targetPitch), String.format(java.util.Locale.ROOT, "%.2f", error()), settleLogged,
                    userMoved, String.format(java.util.Locale.ROOT, "%.1f", elapsedTicks), clock.getAsInt());
        }
        active = false;
        humanized = false;
        userMoved = false;
        lastFrameNanos = 0L;
        overshootYaw = 0f;
        overshootPitch = 0f;
        feintYaw = 0f;
        feintPitch = 0f;
        curve = false;
        rebase();
    }

    public static boolean isActive() {
        return active;
    }

    /** Forget the last applied rotation after a server-driven one (the teleport reply), so it is not read as the mouse. */
    public static void rebase() {
        lastAppliedYaw = Float.NaN;
        lastAppliedPitch = Float.NaN;
    }

    /** Remaining angular error to the target (degrees), ignoring the humanization offsets. */
    public static float error() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !active) {
            return 0f;
        }
        return Math.max(Math.abs(Mth.wrapDegrees(targetYaw - player.getYRot())),
                Math.abs(Mth.wrapDegrees(targetPitch - player.getXRot())));
    }

    /** SimonSays' "settled near center": close to the target AND the overshoot/feint tails are gone. */
    public static boolean settled(float degrees) {
        return active && error() < degrees && Math.abs(overshootYaw) < 0.3f && Math.abs(overshootPitch) < 0.3f
                && feintYaw == 0f && feintPitch == 0f;
    }

    /**
     * True when the player has turned the mouse since this class last wrote the rotation. A LATCH set inside
     * {@link #frame()}: a per-tick comparison by the caller can never be true, because the frame step has already
     * overwritten the mouse input by then.
     */
    public static boolean userMovedCamera(LocalPlayer player) {
        return userMoved;
    }

    /** Clears the latch - called whenever a new approach begins or the controller is stopped. */
    public static void clearUserMoved() {
        userMoved = false;
    }

    /** Per-render-frame step (a 20Hz tick update looks stepped). */
    public static void frame() {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (!active || player == null) {
            lastFrameNanos = 0L;
            return;
        }
        long now = System.nanoTime();
        double dtTicks = lastFrameNanos == 0L ? 1.0 : (now - lastFrameNanos) / 50_000_000.0;
        lastFrameNanos = now;
        dtTicks = Mth.clamp(dtTicks, 0.0, 3.0); // a lag spike / alt-tab must not produce one huge jump
        elapsedTicks += (float) dtTicks;

        float currentYaw = player.getYRot();
        float currentPitch = player.getXRot();
        // Check BEFORE writing: the write below replaces the player's own mouse movement.
        if (!Float.isNaN(lastAppliedYaw)
                && (Math.abs(Mth.wrapDegrees(currentYaw - lastAppliedYaw)) > 0.05f
                    || Math.abs(currentPitch - lastAppliedPitch) > 0.05f)) {
            if (!userMoved) {
                LOGGER.info("[RouteRotation] user moved the camera: yaw {} -> {}, pitch {} -> {}, tick {}",
                        Float.toString(lastAppliedYaw), Float.toString(currentYaw), Float.toString(lastAppliedPitch),
                        Float.toString(currentPitch), clock.getAsInt());
            }
            userMoved = true;
        }
        float rawYaw = targetYaw;
        float rawPitch = targetPitch;

        if (curve) {
            // Rise over the first 3 ticks, then decay - a slight arc, never a detour (1 degree peak).
            boolean yawDominant = Math.abs(Mth.wrapDegrees(rawYaw - currentYaw))
                    >= Math.abs(Mth.wrapDegrees(rawPitch - currentPitch));
            float t = elapsedTicks;
            float magnitude = t <= 3f ? (t / 3f) : (float) Math.pow(0.35, t - 3f);
            float offset = magnitude * curveSign;
            if (yawDominant) {
                rawPitch += offset;
            } else {
                rawYaw += offset;
            }
        }

        rawYaw += overshootYaw;
        rawPitch += overshootPitch;
        double overshootDecay = Math.pow(0.35, dtTicks);
        overshootYaw *= (float) overshootDecay;
        overshootPitch *= (float) overshootDecay;
        if (Math.abs(overshootYaw) < 0.05f) {
            overshootYaw = 0f;
        }
        if (Math.abs(overshootPitch) < 0.05f) {
            overshootPitch = 0f;
        }

        if (feintYaw != 0f || feintPitch != 0f) {
            // Rise-then-fade envelope so both the reach toward the next node and the return are real motion.
            float ft = elapsedTicks;
            float envelope = ft <= 4f ? (ft / 4f) : (float) Math.pow(0.7, ft - 4f);
            rawYaw += feintYaw * envelope;
            rawPitch += feintPitch * envelope;
            if (envelope < 0.03f) {
                feintYaw = 0f;
                feintPitch = 0f;
            }
        }

        // Delta from the RUNNING yaw - never an assignment of a wrapped absolute (Rotation 360 rule).
        float yawDelta = Mth.wrapDegrees(rawYaw - currentYaw);
        float pitchDelta = Mth.wrapDegrees(rawPitch - currentPitch);
        float frameSmoothing = 1f - (float) Math.pow(1.0 - smoothing, dtTicks);
        float newYaw = currentYaw + yawDelta * frameSmoothing;
        float newPitch = Mth.clamp(currentPitch + pitchDelta * frameSmoothing, -90f, 90f);
        // The last 0.01 degree lands EXACTLY on the target (an exponential ease stalls short; crypt and Kill Mimic
        // fire only at pitch 90.0).
        if (Math.abs(rawPitch - newPitch) < 0.01f) {
            newPitch = Mth.clamp(rawPitch, -90f, 90f);
        }
        // On the target pitch the arc's tail stops, so the camera stays EXACTLY on it.
        if (newPitch == Mth.clamp(targetPitch, -90f, 90f) && overshootPitch == 0f && feintPitch == 0f) {
            curve = false;
        }
        if (com.killer560.hub.privacy.LookDither.humanizing) {
            float[] r = com.killer560.hub.privacy.LookDither.humanized(currentYaw, currentPitch, newYaw, newPitch);
            newYaw = r[0];
            newPitch = r[1];
        }
        player.setYRot(newYaw);
        player.setYHeadRot(newYaw);
        player.setXRot(newPitch);
        lastAppliedYaw = player.getYRot();
        lastAppliedPitch = player.getXRot();
        if (!settleLogged && settled(1.0f)) {
            settleLogged = true;
            LOGGER.info("[RouteRotation] settled within 1 deg of yaw {} pitch {} at yaw {} pitch {} after {} tick(s), tick {}",
                    Float.toString(targetYaw), Float.toString(targetPitch), Float.toString(lastAppliedYaw),
                    Float.toString(lastAppliedPitch), String.format(java.util.Locale.ROOT, "%.1f", elapsedTicks),
                    clock.getAsInt());
        }
    }
}
