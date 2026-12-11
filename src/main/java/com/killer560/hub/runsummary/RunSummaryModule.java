package com.killer560.hub.runsummary;

import com.killer560.hub.gui.tab.RunSummaryTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Run Summary and /runlog. */
public final class RunSummaryModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", RunSummaryTab::new);
        com.killer560.hub.runsummary.RunSummaryFeature.register();
        com.killer560.hub.runsummary.RunLogCommands.register();
    }
}
