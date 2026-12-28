package com.killer560.hub.gui.tab;

import com.killer560.hub.arrowpoison.ArrowPoison;

/** Arrow Poison (HUD): what is counted and when it warns, see {@link ArrowPoison}. */
public class ArrowPoisonTab extends IslandFeatureTab {

    public ArrowPoisonTab() {
        super("Arrow Poison", ArrowPoison.CFG, false, "Arrow poisons left, as a HUD.");
    }

    @Override
    protected void rows(Rows r) {
        r.cycle("Count", "kind", ArrowPoison.KINDS.length, i -> ArrowPoison.KINDS[i]);
        r.toggle("Only In Dungeons", "dungeonsOnly");
        r.autoColor("Text Color", "color", ArrowPoison::color);
        r.toggle("Warn When Taking Out A Bow", "warn", true);
        r.slider("Warn Below", "warnBelow", "");
        r.toggle("Warning Sound", "sound");
        r.when("Warn When Taking Out A Bow", "Warn Below", "Warning Sound");
    }
}
