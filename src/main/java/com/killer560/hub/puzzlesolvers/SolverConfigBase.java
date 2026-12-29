package com.killer560.hub.puzzlesolvers;

/** The switch every puzzle solver config shares. */
abstract class SolverConfigBase {

    protected boolean enabled = false;

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    /** The stored switch alone (no Skyblock Only gate): FeatureBits' gate. */
    public boolean isEnabledRaw() { return enabled; }

    /** The puzzle's room, as {@code PuzzleHooks.autoPlays} knows it. */
    abstract String room();

    /** Whether the solver computes: for him (its switch, which alone decides what is drawn and said) or for the auto
     *  that plays the puzzle. */
    public boolean isNeeded() { return isNeededRaw() && com.killer560.hub.util.SkyblockGate.allows(); }

    /** The stored switches alone: FeatureBits' gate. */
    public boolean isNeededRaw() { return enabled || com.killer560.hub.autopuzzles.PuzzleHooks.autoPlays.test(room()); }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }
}
