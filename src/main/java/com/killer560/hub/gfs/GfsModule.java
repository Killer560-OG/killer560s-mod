package com.killer560.hub.gfs;

import com.killer560.hub.gui.tab.LegitGfsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Legit GFS. */
public final class GfsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", LegitGfsTab::new);
        ctx.config(LegitGfs::reload);
        LegitGfs.register();
    }
}
