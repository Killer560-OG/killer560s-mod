package com.killer560.hub.trajectories;

import com.killer560.hub.gui.tab.TrajectoriesTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Trajectories. */
public final class TrajectoriesModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", TrajectoriesTab::new);
        ctx.config(TrajectoriesConfig::load);
        TrajectoriesFeature.register();
    }
}
