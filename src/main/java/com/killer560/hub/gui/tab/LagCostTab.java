package com.killer560.hub.gui.tab;

import com.killer560.hub.lagcost.LagCost;

/** Lag Cost (Dungeons): the switch alone, see {@link LagCost}. */
public class LagCostTab extends IslandFeatureTab {

    public LagCostTab() {
        super("Lag Cost", LagCost.CFG, false, "What lag cost you, after each run.");
    }

    @Override
    protected void rows(Rows r) {
    }
}
