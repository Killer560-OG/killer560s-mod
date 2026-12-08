package com.killer560.hub.gui.tab;

import com.killer560.hub.privacy.Fingerprint;

/** Fingerprint Scramble: just its switch, see {@link Fingerprint}. */
public class FingerprintScrambleTab extends IslandFeatureTab {

    public FingerprintScrambleTab() {
        super("Fingerprint Scramble", Fingerprint.CFG, false, "Shows servers a plain vanilla game.");
    }

    @Override
    protected void rows(Rows r) {
    }
}
