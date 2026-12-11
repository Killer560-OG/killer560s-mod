package com.killer560.hub.runstats;

import com.killer560.hub.gui.tab.RunStatsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Run Stats. */
public final class RunStatsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", RunStatsTab::new);
        ctx.config(RunStatsConfig::load);
        com.killer560.hub.runstats.RunStatsFeature.register();
    }
}
