package com.killer560.hub.util;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * Holds the CAMERA still while something else turns the player's real yaw and pitch (the trick AP3's Camera Planner uses).
 * <p>
 * The real rotation still happens, but {@code LocalPlayer#getViewYRot / getViewXRot} answer with the held view, and only
 * the camera and the crosshair pick read those; movement, {@code sendPosition} and the player model never do, so nothing
 * the server receives changes.
 * <p>
 * A hold is a LEASE: whoever is turning him re-asserts it each rotation, and it lapses on its own {@link #STALE_MS}
 * after the last assertion, so a canceled or crashed owner can never leave him stuck looking the wrong way. While held,
 * his mouse steers the held view rather than his real body ({@code Ap3MouseYawMixin}).
 */
public final class ViewFreeze {

    /** A lease lapses this long after the last {@link #hold} (about eight ticks). */
    private static final long STALE_MS = 400L;
    /** ...and not before eight client ticks have passed too, so a stalled frame between a turn and its hand-back does not
     *  drop the lease; capped at {@link #MAX_STALL_MS} so a stopped game does not hold it for good. */
    private static final long STALE_TICKS = 8L;
    private static final long MAX_STALL_MS = 5000L;

    private static float yaw = Float.NaN;
    private static float pitch = Float.NaN;
    private static long heldUntil;
    private static long heldTick;
    /** Every {@link #hold} ever made, so an owner can tell whether anybody else has held the camera since it did. */
    private static long holds;
    /** The view at the end of the last lease and the tick it ended: a hold taken right after it in the same tick carries on
     *  from there, and an owner who joined that lease hands back to it. */
    private static float lastYaw = Float.NaN;
    private static float lastPitch = Float.NaN;
    private static long endedTick = Long.MIN_VALUE / 2;
    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-viewfreeze");

    private ViewFreeze() {
    }

    /**
     * Take or renew the lease. The view is captured on the FIRST hold of a run and kept from then on.
     *
     * @param currentYaw   his real yaw right now, used only if this is the first hold
     * @param currentPitch his real pitch right now, same
     */
    public static void hold(float currentYaw, float currentPitch) {
        holds++;
        if (!isHeld()) {
            yaw = currentYaw;
            pitch = currentPitch;
            LocalPlayer p = net.minecraft.client.Minecraft.getInstance().player;
            if (ActionGate.currentTick() == endedTick && !Float.isNaN(lastYaw)) {
                // A lease ended earlier this tick (its owner put the body under that view): carry on with that view.
                yaw = lastYaw;
                pitch = lastPitch;
            } else if (p != null && !p.isPassenger()) {
                // AP3's own view (or Freeze State) is on screen: hold what he SEES, not the body AP3 is turning.
                float vy = p.getViewYRot(1f);
                float vp = p.getViewXRot(1f);
                if (vy != p.getYRot() || vp != p.getXRot()) {
                    yaw = vy;
                    pitch = vp;
                }
            }
        }
        heldUntil = System.currentTimeMillis() + STALE_MS;
        heldTick = ActionGate.currentTick();
    }

    /** Give the camera straight back. Optional - a lease lapses by itself; this is for a clean, instant handover. */
    public static void release() {
        if (!Float.isNaN(yaw)) {
            lastYaw = yaw;
            lastPitch = pitch;
            endedTick = ActionGate.currentTick();
        }
        yaw = Float.NaN;
        pitch = Float.NaN;
        heldUntil = 0L;
    }

    /** A feature held the camera (turned the body) this client tick or the one before. */
    static boolean heldLately() { return ActionGate.currentTick() - heldTick <= 1; }

    /** The number of {@link #hold} calls so far (TurnFirst never takes away a hold somebody else renewed). */
    public static long holdCount() { return holds; }

    /** Held from the first {@link #hold} until a release, or until {@link #startTick} finds the lease lapsed; a game that
     *  stops ticking lets go after {@link #MAX_STALL_MS}. */
    public static boolean isHeld() {
        return !Float.isNaN(yaw) && System.currentTimeMillis() < heldUntil - STALE_MS + MAX_STALL_MS;
    }

    private static boolean lapsed() {
        long now = System.currentTimeMillis();
        return now >= heldUntil && (now >= heldUntil - STALE_MS + MAX_STALL_MS || ActionGate.currentTick() - heldTick >= STALE_TICKS);
    }

    /** START of every client tick (after ActionGate's): a lease nobody renewed lapses here, and the body goes under the
     *  view he was steering first, so the camera stays where it was. */
    public static void startTick(net.minecraft.client.Minecraft client) {
        if (Float.isNaN(yaw) || !lapsed() && client.player != null) return;
        LocalPlayer p = client.player;
        // AP3's own view (or Freeze State) is on screen: that layer hands the body back itself.
        if (p != null && !p.isPassenger() && p.getViewYRot(1f) == yaw) {
            float off = Math.abs(Mth.wrapDegrees(yaw - p.getYRot())) + Math.abs(pitch - p.getXRot());
            if (off > 0.01f) {
                LOGGER.info("[ViewFreeze] lease lapsed with the body {} deg off the view: body given back to yaw {} pitch {}",
                        String.format(java.util.Locale.ROOT, "%.1f", off), String.format(java.util.Locale.ROOT, "%.2f", yaw),
                        String.format(java.util.Locale.ROOT, "%.2f", pitch));
            }
            giveBackBody(p);
        }
        release();
    }

    /**
     * Turns the body under the held view (a yaw within a whole number of turns of it) so nothing moves on screen, and
     * starts the in-tick frames from that view (yRotO/xRotO still hold the body from the tick's start). The hand sway is
     * shifted by the same whole turns. Call before {@link #release}; nothing happens when nothing is held.
     */
    public static void giveBackBody(LocalPlayer player) {
        giveBackBody(player, viewYaw(), viewPitch());
    }

    /** {@link #giveBackBody} to a given view (yaw in any wrapping; pitch clamped to +-90). */
    public static void giveBackBody(LocalPlayer player, float viewYaw, float viewPitch) {
        if (player == null || Float.isNaN(viewYaw)) return;
        float y = PlaceRotationGuard.shortWay(player.getYRot() + Mth.wrapDegrees(viewYaw - player.getYRot()));
        float x = Mth.clamp(viewPitch, -90f, 90f);
        player.setYRot(y);
        player.setYHeadRot(y);
        player.setXRot(x);
        player.yRotO = y;
        player.xRotO = x;
        HandDigAim.bodyGivenBack();
        float shift = y - viewYaw;
        player.yBob += shift;
        player.yBobO += shift;
    }

    /** The held view, or when nothing is held the view the last lease ended on (NaN before any). */
    public static float lastViewYaw() { return isHeld() ? yaw : lastYaw; }

    public static float lastViewPitch() { return isHeld() ? pitch : lastPitch; }

    /** The held view yaw, or NaN when nothing is held. Never wrapped to 0-360 (that would jump the camera). */
    public static float viewYaw() { return isHeld() ? yaw : Float.NaN; }

    public static float viewPitch() { return isHeld() ? pitch : Float.NaN; }

    /**
     * Every client tick, at its END (after {@code aiStep} moved the hand sway toward the real rotation): while held, the
     * hand chases the held view instead, as {@code Ap3Executor.tickView} does.
     */
    public static void followHandSway(LocalPlayer player) {
        if (player == null || !isHeld()) return;
        player.yBob = player.yBobO + (yaw - player.yBobO) * 0.5f;
        player.xBob = player.xBobO + (pitch - player.xBobO) * 0.5f;
    }

    /** While held: the held view itself is turned to this look, so the camera shows it (a door he is made to face). */
    public static void look(float newYaw, float newPitch) {
        if (!isHeld()) return;
        yaw = newYaw;
        pitch = Mth.clamp(newPitch, -90f, 90f);
    }

    /** His mouse, moving the held view instead of his body. */
    public static void turnView(float dYaw, float dPitch) {
        if (!isHeld()) return;
        yaw += dYaw;
        pitch = Mth.clamp(pitch + dPitch, -90f, 90f);
    }
}
