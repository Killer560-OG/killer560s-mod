package com.killer560.hub.util;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * Holds the CAMERA still while something else turns the player's real yaw and pitch.
 * <p>
 * killer560 (2026-09-27): "For all of the auto puzzles, if it goes to reposition I should have my camera put into
 * a similar free state as ap3 so my vision isn't gonna give me epileptic attacks as it rotates everywhere."
 * <p>
 * Exactly the trick AP3's Camera Planner already uses, lifted somewhere both can reach it. The real rotation still
 * happens - the aim has to be real or the shot misses and the server sees something different from the client -
 * but {@code LocalPlayer#getViewYRot / getViewXRot} answer with the held view instead, and those two are read by
 * the camera and the crosshair pick ONLY. Movement ({@code getYRot()} in travel), {@code sendPosition} and the
 * player model never call them, so nothing Hypixel receives changes by a degree. That is the whole reason this is
 * safe to do: it is a lie told to the monitor, not to the server.
 * <p>
 * <b>It releases itself.</b> A puzzle that throws, is canceled, or simply stops mid-rotation must never be able
 * to leave him stuck looking the wrong way, and relying on every caller to run a release in a finally block is
 * exactly the kind of promise that gets broken once and then never noticed. So a hold is a LEASE: whoever is
 * turning him re-asserts it each time it rotates, and it lapses on its own {@link #STALE_MS} after the last
 * assertion. Nothing to leak.
 * <p>
 * While held, his mouse steers the held view rather than his real body ({@code Ap3MouseYawMixin}), which is what
 * makes it a free camera instead of a frozen one - he can look around while the puzzle works.
 */
public final class ViewFreeze {

    /** A lease lapses this long after the last {@link #hold}. About eight ticks - long enough to span the gaps
     *  between a solver's rotations, short enough that a solver stopping is unnoticeable. */
    private static final long STALE_MS = 400L;
    /** ...and not before eight client ticks have passed too: a frame that stalls past STALE_MS between a turn and its
     *  hand-back must not drop the lease (the camera followed the turned body 180 degrees and the hand-back kept it,
     *  leverquar-1122), capped at {@link #MAX_STALL_MS} so a stopped game does not hold it for good. */
    private static final long STALE_TICKS = 8L;
    private static final long MAX_STALL_MS = 5000L;

    private static float yaw = Float.NaN;
    private static float pitch = Float.NaN;
    private static long heldUntil;
    private static long heldTick;
    /** Every {@link #hold} ever made, so an owner can tell whether anybody else has held the camera since it did. */
    private static long holds;
    /** The view at the end of the last lease (released or lapsed) and the tick it ended: a hold taken right after it
     *  in the same tick carries on from there, and an owner who joined that lease hands back to it (viewback-1201). */
    private static float lastYaw = Float.NaN;
    private static float lastPitch = Float.NaN;
    private static long endedTick = Long.MIN_VALUE / 2;
    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-viewfreeze");

    private ViewFreeze() {
    }

    /**
     * Take or renew the lease. The view is captured on the FIRST hold of a run and kept from then on, so a solver
     * rotating repeatedly does not drag the camera along one step at a time - which would be the very whipping
     * this exists to stop.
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
                // A lease ended earlier in this tick (no frame, so no mouse turn, since; its owner put the body under that view) while this owner is still
                // turning: carry on with that view, not this owner's turned body (viewback-1201: the camera jumped to an
                // aura's aim when Auto Routes gave its hold back under it).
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

    /** The number of {@link #hold} calls so far (see util/TurnFirst: it never takes away a hold somebody else renewed). */
    public static long holdCount() { return holds; }

    /** Held from the first {@link #hold} until a release, or until {@link #startTick} finds the lease lapsed and hands
     *  the body back (a lapse between two ticks must not show the turned body for a frame); a game that stops ticking
     *  lets go after {@link #MAX_STALL_MS}. */
    public static boolean isHeld() {
        return !Float.isNaN(yaw) && System.currentTimeMillis() < heldUntil - STALE_MS + MAX_STALL_MS;
    }

    private static boolean lapsed() {
        long now = System.currentTimeMillis();
        return now >= heldUntil && (now >= heldUntil - STALE_MS + MAX_STALL_MS || ActionGate.currentTick() - heldTick >= STALE_TICKS);
    }

    /**
     * START of every client tick (after ActionGate's): a lease nobody renewed lapses here, and the body goes under the view
     * he was steering first, so the camera stays where it was. Until viewback-1201 a lapse simply let go and the camera
     * fell onto the body wherever the last owner had turned it (an owner that stopped mid-turn, an auto puzzle's
     * rotateCamera, a second aura's hand-back to the first one's aim): "my head won't face the way my mouse is looking".
     */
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
     * starts the in-tick frames from that view: the frames until the next tick lerp from yRotO/xRotO, which still hold
     * the body from the tick's start, so without them the crosshair swings and slides back (ssnap-1112). The hand sway is
     * shifted by the same whole turns. Call before {@link #release}; nothing happens when nothing is held.
     */
    public static void giveBackBody(LocalPlayer player) {
        giveBackBody(player, viewYaw(), viewPitch());
    }

    /** {@link #giveBackBody} to a given view (yaw in any wrapping; pitch clamped to +-90). */
    public static void giveBackBody(LocalPlayer player, float viewYaw, float viewPitch) {
        if (player == null || Float.isNaN(viewYaw)) return;
        float y = player.getYRot() + Mth.wrapDegrees(viewYaw - player.getYRot());
        float x = Mth.clamp(viewPitch, -90f, 90f);
        player.setYRot(y);
        player.setYHeadRot(y);
        player.setXRot(x);
        player.yRotO = y;
        player.xRotO = x;
        float shift = y - viewYaw;
        player.yBob += shift;
        player.yBobO += shift;
    }

    /** The held view, or when nothing is held the view the last lease ended on (NaN before any). */
    public static float lastViewYaw() { return isHeld() ? yaw : lastYaw; }

    public static float lastViewPitch() { return isHeld() ? pitch : lastPitch; }

    /** The held view yaw, or NaN when nothing is held. Deliberately NOT wrapped to 0-360 - see the mod's standing
     *  rule about running rotation values; this is a view, and wrapping it would jump the camera. */
    public static float viewYaw() { return isHeld() ? yaw : Float.NaN; }

    public static float viewPitch() { return isHeld() ? pitch : Float.NaN; }

    /**
     * Every client tick, at its END - after {@code LocalPlayer.aiStep} has moved the first-person hand sway toward the
     * REAL rotation: while held, the hand chases the held view instead, with the same half-a-tick chase vanilla uses.
     * AP3's own view freeze does exactly this ({@code Ap3Executor.tickView}); without it the hand swings across the
     * screen on every aim even though the camera stays put.
     */
    public static void followHandSway(LocalPlayer player) {
        if (player == null || !isHeld()) return;
        player.yBob = player.yBobO + (yaw - player.yBobO) * 0.5f;
        player.xBob = player.xBobO + (pitch - player.xBobO) * 0.5f;
    }

    /** His mouse, moving the held view instead of his body. */
    public static void turnView(float dYaw, float dPitch) {
        if (!isHeld()) return;
        yaw += dYaw;
        pitch = Mth.clamp(pitch + dPitch, -90f, 90f);
    }
}
