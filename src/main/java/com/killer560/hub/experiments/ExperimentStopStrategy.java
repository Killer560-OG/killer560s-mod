package com.killer560.hub.experiments;

/** How autonomous mode decides when to back out of a Chronomatron/Ultrasequencer round. */
public enum ExperimentStopStrategy {
    /** Stops once auto-detection (the "Chain of N:"/"Series of N:" lore on a stakes screen) says the max click bonus is reached.
     *  If that lore is never found, this mode never backs out on its own. */
    MAX_CLICKS("Max Clicks (auto-detect)"),
    /** Ignores the click-bonus entirely and just runs up to the Hypixel Wiki's documented reward
     *  cap (15 for Chronomatron, 20 for Ultrasequencer) - maximizes raw Enchanting XP instead. */
    MAX_XP("Max XP (goes until reward cap)");

    public final String displayName;

    ExperimentStopStrategy(String displayName) {
        this.displayName = displayName;
    }

    public ExperimentStopStrategy next() {
        ExperimentStopStrategy[] vals = values();
        return vals[(this.ordinal() + 1) % vals.length];
    }

    public ExperimentStopStrategy previous() {
        ExperimentStopStrategy[] vals = values();
        return vals[(vals.length + this.ordinal() - 1) % vals.length];
    }
}
