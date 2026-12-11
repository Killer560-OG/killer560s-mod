package com.killer560.hub.reparty;

import com.killer560.hub.gui.tab.RepartyTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Reparty. */
public final class RepartyModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", RepartyTab::new);
        ctx.config(RepartyConfig::load);
        RepartyFeature.register();
    }
}
