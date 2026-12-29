package com.killer560.hub.util;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * Aims an automated action the way a vanilla client's would be aimed: the player's BODY (the rotation every packet
 * reports) is turned to the action's look on the action's own tick while the CAMERA is held still with
 * {@link ViewFreeze}; the body is given back to the held view a tick after the owner stops acting.
 * <p>
 * Why: a use packet carrying a rotation no movement packet reports is not something a vanilla client sends, and
 * GrimAC's BadPacketsJ flags it. With the body turned, the tick's movement packet reports the use's rotation.
 * <p>
 * One instance per owner (Auto Routes, the Interactive Map's executor), so one finishing never gives back a view the
 * other is still turning.
 */
public final class BodyAim {

    /** Run after every rotation write this class makes (Auto Routes rebases its camera-turn detector). */
    private final Runnable onWrite;
    /** True while this owner has turned his body and holds the camera. */
    private boolean held;
    /** Ticks of {@link #tick} since the body was last turned; the view is given back at >= 1, once the action tick's
     *  movement packet has reported its rotation. */
    private int ticksSinceTurn;

    public BodyAim(Runnable onWrite) { this.onWrite = onWrite; }

    /**
     * Turns the BODY to {@code yaw}/{@code pitch} - a yaw already expressed on the running (unwrapped) yaw, pitch kept
     * within +-90 - while the camera stays where he had it.
     */
    public void turn(LocalPlayer player, float yaw, float pitch) {
        ViewFreeze.hold(player.getYRot(), player.getXRot());
        held = true;
        ticksSinceTurn = 0;
        player.setYRot(yaw);
        player.setYHeadRot(yaw);
        player.setXRot(Mth.clamp(pitch, -90f, 90f));
        onWrite.run();
    }

    /** {@link #turn} to a target yaw given in any wrapping: the same direction as a delta on his running yaw. */
    public void turnTo(LocalPlayer player, float targetYaw, float pitch) {
        turn(player, player.getYRot() + Mth.wrapDegrees(targetYaw - player.getYRot()), pitch);
    }

    /**
     * {@link #turnTo} for an action he should SEE: the camera takes the same look, so the server's look and his screen both
     * face the target, and the hand-back leaves him looking at it (a wither or blood door, killer560 2026-12-02: "it should
     * do both"). Same tick, same packets as {@link #turnTo}; only the held view differs.
     */
    public void turnToShown(LocalPlayer player, float targetYaw, float pitch) {
        turnTo(player, targetYaw, pitch);
        ViewFreeze.look(player.getYRot(), player.getXRot());
    }

    /** {@link #turn} with the camera taking the look too (see {@link #turnToShown}). */
    public void turnShown(LocalPlayer player, float yaw, float pitch) {
        turn(player, yaw, pitch);
        ViewFreeze.look(player.getYRot(), player.getXRot());
    }

    /**
     * Every client tick, before the owner acts: keeps the camera held while {@code acting}, and otherwise - once at
     * least one movement packet has reported the last action's rotation - turns the body back to the held view and
     * releases the camera.
     */
    public void tick(LocalPlayer player, boolean acting) {
        if (!held) return;
        if (player == null) {
            held = false;
            ViewFreeze.release();
            return;
        }
        ticksSinceTurn++;
        if (acting || ticksSinceTurn < 1 || HotbarSelect.usesInWireTick() > 0) {   // giving back is a turn too (BadPacketsJ)
            ViewFreeze.hold(player.getYRot(), player.getXRot());
            return;
        }
        giveBack(player);
    }

    /** Now: the body back to the held view (his mouse movement included) and the camera released; nothing if not held. */
    public void giveBack(LocalPlayer player) {
        if (!held || player == null) return;
        ViewFreeze.giveBackBody(player);
        ViewFreeze.release();
        held = false;
        onWrite.run();
    }

    public boolean isHeld() { return held; }
}
