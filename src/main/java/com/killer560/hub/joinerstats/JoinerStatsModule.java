package com.killer560.hub.joinerstats;

import com.killer560.hub.gui.tab.JoinerStatsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Joiner Stats. */
public final class JoinerStatsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", JoinerStatsTab::new);
        ctx.searchAlias("who joined", "joiner stats");
        ctx.searchAlias("who just joined", "joiner stats");
        ctx.searchAlias("join stats", "joiner stats");
        ctx.searchAlias("party join", "joiner stats");
        JoinerStats.register();
    }
}
