package com.killer560.hub.playerstats;

import com.killer560.hub.util.ActionGate;

/** Logs how long each automated use stood still for mana, one line a wait, so a slow clear says how much of it was mana. */
public final class ManaWaits {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-playerstats");

    private static String what;
    private static int ticks;
    private static long lastTick;
    private static long startMana;

    private ManaWaits() {
    }

    /**
     * Asked every tick {@code use} could go. @param use "trip warp", "route warp" or "route cast" @return {@code waits}.
     * A wait whose use was dropped is logged at the next use of any kind.
     */
    public static boolean note(String use, boolean waits) {
        long now = ActionGate.currentTick();
        if (what != null && (!waits || !what.equals(use) || now - lastTick > 1)) {
            LOGGER.info("[Mana] {} waited {} tick(s) for mana, from {} to {} of {}", what, ticks, startMana,
                    PlayerStatsFeature.manaNow(), PlayerStatsFeature.manaMaxNow());
            what = null;
        }
        if (waits) {
            if (what == null) {
                what = use;
                ticks = 0;
                startMana = PlayerStatsFeature.manaNow();
            }
            if (ticks == 0 || now != lastTick) {
                ticks++;
            }
            lastTick = now;
        }
        return waits;
    }
}
