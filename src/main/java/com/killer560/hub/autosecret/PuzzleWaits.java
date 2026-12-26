package com.killer560.hub.autosecret;

import com.killer560.hub.autoclear.AutoClearFeature;
import com.killer560.hub.autopuzzles.AutoWater;
import com.killer560.hub.puzzlesolvers.WaterSolverFeature;
import com.killer560.hub.util.SessionRecorderSink;
import net.minecraft.world.phys.Vec3;

/**
 * Leave Rooms Early: Water Board. The next lever's due tick is known once the water is open ({@link AutoWater#leverDueIn}) and
 * nobody is needed until then, so Dungeons Autopilot spends the wait on a nearby room whose visit, trip back and
 * {@link #MARGIN_TICKS} fit inside it: the lever goes on the tick it would have anyway, and a visit that runs long is cut
 * short in time ({@link #late}). After the last lever only the chest is left, locked until the water is through: he goes on
 * with the run and comes back for it ({@link AutoSecretFeature#leaveForChest}).
 * Ice Fill is never left (leaving resets it); Ice Path, Blaze and Boulder have no window long enough. The visit itself is
 * {@link AutoSecretFeature}'s puzzle gap, shared with Tic Tac Toe.
 */
final class PuzzleWaits {
    /** Ticks kept spare over the visit and the trip back: the trip's search and landing, and the warp onto the lever spot. */
    static final int MARGIN_TICKS = 20;
    /** Rooms on the map path a strict gap may go: a room priced in from its own clear cost (trip in, its tiles or
     *  learned median) can still be further than its straight line, so far rooms are not tried at all. */
    static final int MAX_ROOMS_AWAY = 3;
    /** The visit estimate is padded by this much before it must fit (clears ran 1.3-3x their estimate in the sims). */
    static final double WORK_PAD = 1.3;
    /** The client tick the puzzle's next step is due while out on a gap under this switch, else -1. */
    private static long dueTick = -1L;
    /** The Water Board lever count whose wait was last weighed, so each wait is weighed once. */
    private static int weighedWater = -1;

    private PuzzleWaits() {
    }

    static boolean on() {
        return AutoSecretConfig.getInstance().leavesWaterBoard();
    }

    /** Ticks to Water Board's next lever when that wait may be left now (weighed once per lever), else -1. */
    static long waterWindow() {
        long left = on() ? AutoWater.leverDueIn() : -1L;
        int counted = WaterSolverFeature.getCountedClicks();
        if (left < 0 || counted == weighedWater) {
            return -1L;
        }
        weighedWater = counted;
        return left;
    }

    /** A gap left {@code puzzle} with {@code window} ticks to its next step. */
    static void left(String puzzle, long window) {
        dueTick = SessionRecorderSink.tick() + window;
        if ("Water Board".equals(puzzle)) {
            WaterSolverFeature.keepBoardWhileAway();
        }
    }

    /** The gap is over (back to the puzzle, or the puzzle no longer waits). */
    static void back() {
        dueTick = -1L;
    }

    /** Out on a gap under this switch, and the trip back from {@code pos} to {@code board} would only just make it, set off {@code in} ticks from now. */
    static boolean late(Vec3 pos, Vec3 board, double in) {
        return dueTick >= 0 && pos != null && board != null && SessionRecorderSink.tick() + in + AutoClearFeature.etherTicks(pos, board)
                + AutoClearFeature.ETHER_FIXED_TICKS + MARGIN_TICKS / 2 >= dueTick;
    }

    static void reset() {
        dueTick = -1L;
        weighedWater = -1;
    }
}
