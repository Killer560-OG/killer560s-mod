package com.killer560.hub.lfg;

import com.killer560.hub.gui.tab.CustomPartyFinderTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Custom Party Finder (/pf). */
public final class LfgModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", CustomPartyFinderTab::new);
        ctx.config(LfgConfig::load);
        LfgFeature.register();
        LfgCommands.register();
    }
}
