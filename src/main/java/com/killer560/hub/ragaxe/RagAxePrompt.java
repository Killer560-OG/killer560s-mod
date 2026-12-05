package com.killer560.hub.ragaxe;

/**
 * The built-in "rag now" prompts: each names a boss-fight moment where the Ragnarock buff should already be up, and the fixed offset from its trigger to it.
 * The axe channels 3 s before the buff applies, so the default lead of 3000 ms prompts one channel before {@link #expectedOffsetMs}; a lead at or above
 * the offset prompts the instant the trigger line lands. {@link #M7_DRAGON_SPAWN} is event-timed off the per-dragon spawn countdown; Necron (8000) and Storm (5000)
 * are estimates; Livid is 19500 ms (390 server ticks, {@code boss.LividSolverFeature}'s invulnerability window).
 */
public enum RagAxePrompt {

    /** M7 P5: "[BOSS] Wither King: I no longer wish to fight, but I know that will not stop you." */
    M7_DRAGONS("M7 Wither King Line", "m7_dragons", 3_000),
    /** M7 P5: each dragon's own spawn countdown (needs the Wither Dragons feature on - see {@link RagAxePrompts}). */
    M7_DRAGON_SPAWN("M7 Dragon Spawns", "m7_dragon_spawn", 0),
    /** F7/M7 P4: "[BOSS] Necron: You went further than any human before, congratulations." */
    M7_NECRON("M7 Necron Drop-down", "m7_necron", 8_000),
    /** F7/M7 P2: "[BOSS] Storm: Pathetic Maxor, just like expected." */
    M7_STORM("M7 Storm (P2)", "m7_storm", 5_000),
    /** F5/M5: "[BOSS] Livid: Welcome, you've arrived right on time. I am Livid, the Master of Shadows." */
    F5_LIVID("F5/M5 Livid", "f5_livid", 19_500);

    public final String label;
    /** Config-key fragment, e.g. {@code ragPrompt_m7_storm_enabled}. */
    public final String key;
    /** ms from the trigger until the moment the buff should already be up (0 = event-timed). */
    public final int expectedOffsetMs;

    RagAxePrompt(String label, String key, int expectedOffsetMs) {
        this.label = label;
        this.key = key;
        this.expectedOffsetMs = expectedOffsetMs;
    }
}
