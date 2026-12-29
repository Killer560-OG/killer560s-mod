package com.killer560.hub.autopuzzles;

import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ViewFreeze;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import org.slf4j.Logger;

/**
 * One auto puzzle's free camera for its WHOLE run (the state AP3 uses): the real body turns to every aim while the camera
 * stays on a held view only his mouse steers ({@link ViewFreeze}). A per-rotation lease lapsed between rotations and
 * threw the camera around.
 * <p>Use: {@link #engage} before the first rotation, {@link #keep} every tick of the run, {@link #release} when it
 * ends (the body turns back under the held view first). Without {@link #keep} the lease lapses on its own.
 */
final class FreeCam {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");

    private final String tag;
    private boolean engaged;
    /** Puzzle free cameras engaged right now, mod-wide (see {@link #anyEngaged}). */
    private static int engagedCount;

    /** Set around a reset in the SAME world (a failed puzzle's restart): {@link #drop} is a {@link #release} for him. */
    private static LocalPlayer sameWorld;

    /** {@code player}: every drop until {@code null} is passed gives the camera back under his view instead. */
    static void dropsRelease(LocalPlayer player) {
        sameWorld = player;
    }

    FreeCam(String tag) {
        this.tag = tag;
    }

    boolean isEngaged() {
        return engaged;
    }

    /**
     * Whether an auto puzzle holds the camera right now. The puzzle autos' click turn asks this: the hold is the auto's
     * own, so the turn goes at once instead of waiting out util/TurnFirst's 10-tick foreign wait.
     */
    static boolean anyEngaged() {
        return engagedCount > 0;
    }

    /** {@link #engage(LocalPlayer, float, float)} from where he is looking now. */
    void engage(LocalPlayer player) {
        if (player != null) {
            engage(player, player.getYRot(), player.getXRot());
        }
    }

    /**
     * Takes the free camera, showing {@code viewYaw}/{@code viewPitch}. A no-op while this run already holds it, and
     * when some other owner is already holding the camera its view is kept rather than replaced.
     */
    void engage(LocalPlayer player, float viewYaw, float viewPitch) {
        if (engaged || player == null) {
            return;
        }
        engaged = true;
        engagedCount++;
        PuzzleHooks.note.accept(tag);
        ViewFreeze.hold(viewYaw, Mth.clamp(viewPitch, -90f, 90f));
        LOGGER.info("[AutoPuzzles] {}: free camera held (view {}/{}, body {}/{}, {} engaged) tick={}", tag,
                String.format(java.util.Locale.ROOT, "%.1f", viewYaw), String.format(java.util.Locale.ROOT, "%.1f", viewPitch),
                String.format(java.util.Locale.ROOT, "%.1f", player.getYRot()),
                String.format(java.util.Locale.ROOT, "%.1f", player.getXRot()), engagedCount,
                com.killer560.hub.util.SessionRecorderSink.tick());
    }

    /** Every tick of the run: renews the lease. Does nothing when not engaged. */
    void keep(LocalPlayer player) {
        if (engaged && player != null) {
            // Renews a spell and never starts one: a spell released or ended with the camera still held stays over.
            if (PuzzleHooks.working.getAsBoolean()) {
                PuzzleHooks.note.accept(tag);
            }
            ViewFreeze.hold(player.getYRot(), player.getXRot());
        }
    }

    /**
     * Ends the run's free camera: the body turns back under the view he is looking at (an ordinary reported rotation),
     * then the camera is let go, so nothing on screen moves.
     */
    void release(LocalPlayer player) {
        if (!engaged) {
            return;
        }
        engaged = false;
        engagedCount = Math.max(0, engagedCount - 1);
        float viewYaw = ViewFreeze.viewYaw();
        float viewPitch = ViewFreeze.viewPitch();
        // The body stays on its own running yaw; giveBackBody shifts the hand sway by the same whole turns, as AP3's releaseView does.
        ViewFreeze.giveBackBody(player);
        ViewFreeze.release();
        LOGGER.info("[AutoPuzzles] {}: free camera released (body turned back under view {}/{}, {} still engaged) tick={}",
                tag, String.format(java.util.Locale.ROOT, "%.1f", viewYaw),
                String.format(java.util.Locale.ROOT, "%.1f", viewPitch), engagedCount,
                com.killer560.hub.util.SessionRecorderSink.tick());
    }

    /**
     * Passes the held camera straight to {@code next} without letting go, so {@code next} carries on from the same view
     * instead of picking its own.
     */
    void handTo(FreeCam next, LocalPlayer player) {
        if (!engaged) {
            return;
        }
        next.engage(player);
        engaged = false;
        engagedCount = Math.max(0, engagedCount - 1);
        LOGGER.info("[AutoPuzzles] {}: free camera handed to {}", tag, next.tag);
    }

    /** A world change: let go without touching a body that may belong to the new world. */
    void drop() {
        if (sameWorld != null) {
            release(sameWorld);
            return;
        }
        if (engaged) {
            engaged = false;
            engagedCount = Math.max(0, engagedCount - 1);
            ViewFreeze.release();
            LOGGER.info("[AutoPuzzles] {}: free camera dropped on a world change", tag);
        }
    }
}
