package com.killer560.hub.livemap.autoclear;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.zpew.ZeroPingEtherwarpConfig;
import com.killer560.hub.zpew.ZpewSource;

/**
 * What the warps of an Auto Clear / Auto Secret trip cost by Multi Warp (acplan-mw-1203, killer560 12-03: "if I am using
 * the one that gives me 10 warps per tick, no matter what distance is essentially no longer a factor"). Without Multi
 * Warp a chain issues one warp a tick and waits on the server, so every warp adds about {@code perWarp} ticks. With Multi
 * Warp for Auto Routes (the group Auto Clear, Auto Secret and Pathfinding trips send under) the whole chain leaves in one
 * burst ({@link ClearExecutor}'s chainInOneTick): No Blink sends up to 10 warps a burst (killer560 12-03: "The max no blink
 * warps should be 10 and blink is 20"), Blink as many as Blink Charge
 * banks (its cap, while it charges or Auto Charge keeps it charging). A burst costs what one warp did plus the wait for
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
        recentLandings[recentLandingNext] = ticks;
        recentLandingNext = (recentLandingNext + 1) % recentLandings.length;
        recentLandingCount = Math.min(recentLandings.length, recentLandingCount + 1);
    }

    public static int landingsMeasured() {
        return recentLandingCount;
    }

    /**
     * Ticks after a use with no landing (and no move) before the warp counts as refused and goes again: twice the slowest
     * of the last few measured landings and two (4 before any), or {@code RightClick.eatenRetryTicks} when longer.
     * Hypixel never acks a bare use. Callers add server lag on top.
     */
    public static int refusedRetryTicks() {
        int travel = recentLandingCount > 0 ? slowestRecentLanding() : 4;
        return Math.max(com.killer560.hub.util.RightClick.eatenRetryTicks(), 2 * travel + 2);
    }

    /**
     * Auto Clear's lost path warp: the slowest of the last few landings plus 3 ticks (150 ms of jitter). Before any
     * landing, {@link #refusedRetryTicks}; not the eaten-use wait, which guesses 300 ms with no ping measured.
     * Callers add server lag on top.
     */
    public static int lostWarpTicks() {
        return recentLandingCount > 0 ? slowestRecentLanding() + 3 : refusedRetryTicks();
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
        if (c.effectiveNoBlink()) {
            return com.killer560.hub.zpew.ZeroPingEtherwarp.oneUsePerTick() ? 1 : com.killer560.hub.zpew.ZeroPingEtherwarp.burstCap(10);
        }
        return Activities.isRunning("blinkcharge") || c.wantsAutoCharge()
                ? com.killer560.hub.zpew.ZeroPingEtherwarp.burstCap(Math.max(1, com.killer560.hub.blink.BlinkCharge.cap())) : 1;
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
