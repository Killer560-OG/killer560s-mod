package com.killer560.hub.gui.tab;

import com.killer560.hub.joinerstats.JoinerStats;

/** Joiner Stats (Dungeons): see {@link JoinerStats}. */
public class JoinerStatsTab extends IslandFeatureTab {

    public JoinerStatsTab() {
        super("Joiner Stats", JoinerStats.CFG, false, "Who just joined your party.");
    }

    @Override
    protected void rows(Rows r) {
        r.toggle("Kick Button", "kickButton");
    }
}
