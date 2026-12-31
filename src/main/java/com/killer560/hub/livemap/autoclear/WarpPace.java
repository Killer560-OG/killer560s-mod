package com.killer560.hub.livemap.autoclear;

import com.killer560.hub.blink.BlinkCharge;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.PingTracker;
import com.killer560.hub.util.ServerLag;
import com.killer560.hub.zpew.ZeroPingEtherwarpConfig;
import com.killer560.hub.zpew.ZpewSource;

/**
 * What the warps of an Auto Clear / Auto Secret trip cost by Multi Warp (acplan-mw-1203). Without Multi
 * Warp a chain issues one warp a tick and waits on the server, so every warp adds about {@code perWarp} ticks. With Multi
 * Warp for Auto Routes (the group Auto Clear, Auto Secret and Pathfinding trips send under) the whole chain leaves in one
 * burst ({@link ClearExecutor}'s chainInOneTick): as many warps as Blink Charge
 * banks (its cap, while it charges or Auto Charge keeps it charging; Auto Charge rests while an automation runs on Hypixel, so
 * there these trips go one warp a tick). A burst costs what one warp did plus the wait for
 * the sneak to be heard, and a trip too short for that to pay goes hop by hop as without Multi Warp, so a trip never
 * costs more than it does with Multi Warp off. Pure reads of the settings, no state: every planner that prices a trip by
 * its warps asks here.
 */
public final class WarpPace {

    private WarpPace() {
    }

    /** Use-to-landing ticks of the last few warps that landed (a ring), for {@link #refusedRetryTicks}. */
    private static final int[] recentLandings = new int[5];
    private static int recentLandingCount;
    private static int recentLandingNext;

    /** Fed by Auto Routes' warps and Auto Clear's path warps, so both judge a missing landing by the same ring. */
    public static void noteLandingTicks(int ticks) {
        noteLandingTicks(ticks, ServerLag.mark());
    }

    /** {@code lag}: the {@link ServerLag#mark} of the use. A stall in between is no part of the pace, and every wait adds it itself. */
    public static void noteLandingTicks(long sinceUse, long lag) {
        int ticks = (int) Math.max(1, sinceUse - ServerLag.ticksSince(lag));
        recentLandings[recentLandingNext] = ticks;
        recentLandingNext = (recentLandingNext + 1) % recentLandings.length;
        recentLandingCount = Math.min(recentLandings.length, recentLandingCount + 1);
    }

    public static int landingsMeasured() {
        return recentLandingCount;
    }

    /**
     * Ticks after a use with no landing (and no move) before the warp counts as refused and goes again: twice the slowest
     * of the last few measured landings and two (4 before any), or {@code RightClick.eatenRetryTicks} when longer. For a
     * use the server never acks; one it acked is judged at the ack ({@code ChestWindows.ran}). Callers add server lag on top.
     */
    public static int refusedRetryTicks() {
        int travel = recentLandingCount > 0 ? slowestRecentLanding() : 4;
        return Math.max(com.killer560.hub.util.RightClick.eatenRetryTicks(), 2 * travel + 2);
    }

    /**
     * A path warp of a trip the server never acks: the slowest of the last few landings plus 3 ticks (150 ms of jitter). Before
     * any landing, {@link #refusedRetryTicks}; not the eaten-use wait, which guesses 300 ms with no ping measured. Never
     * shorter than the round trip now: the ring knows nothing of a connection that just turned slow, and a warp called lost
     * while its landing is on the way is planned again from the wrong spot.
     * Callers add server lag on top.
     */
    public static int lostWarpTicks() {
        return PingTracker.answerTicks(recentLandingCount > 0 ? slowestRecentLanding() + 3 : refusedRetryTicks());
    }

    /** Ticks after its use a warp still on its way has landed by: the slowest recent landing, or the round trip now. */
    public static int landingDueTicks() {
        return Math.max(slowestRecentLanding(), PingTracker.roundTripTicks());
    }

    public static int slowestRecentLanding() {
        int travel = 0;
        for (int i = 0; i < recentLandingCount; i++) {
            travel = Math.max(travel, recentLandings[i]);
        }
        return travel;
    }

    /** Warps one burst sends for a trip: 1 without Multi Warp for Auto Routes. */
    public static int chain() {
        ZeroPingEtherwarpConfig c = ZeroPingEtherwarpConfig.getInstance();
        if (!c.multiWarpsFor(ZpewSource.AUTO_CLEAR)) {
            return 1;
        }
        boolean charges = BlinkCharge.autoRests() ? Activities.isRunning("blinkcharge") && !BlinkCharge.autoCharging()
                : Activities.isRunning("blinkcharge") || c.wantsAutoCharge();
        return charges ? com.killer560.hub.zpew.ZeroPingEtherwarp.burstCap(Math.max(1, BlinkCharge.cap())) : 1;
    }

    /** Ticks the burst waits for the sneak to be heard (ClearExecutor.SNEAK_HEARD_TICKS). */
    private static final double SNEAK_WAIT = 3;

    /**
     * The ticks {@code warps} warps add to a trip at {@code perWarp} ticks a warp alone: {@code perWarp} x the bursts plus
     * the sneak wait, never more than the warps one by one (0 for none).
     */
    public static double ticks(int warps, double perWarp) {
        if (warps <= 0) {
            return 0;
        }
        int chain = chain();
        return chain <= 1 ? perWarp * warps : Math.min(perWarp * warps, perWarp * bursts(warps, chain) + SNEAK_WAIT);
    }

    /** Bursts {@code warps} warps take at {@code chain} a burst (at least one). */
    static int bursts(int warps, int chain) {
        return Math.max(1, (Math.max(1, warps) + Math.max(1, chain) - 1) / Math.max(1, chain));
    }
}
