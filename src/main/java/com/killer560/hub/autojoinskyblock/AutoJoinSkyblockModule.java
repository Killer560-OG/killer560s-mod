package com.killer560.hub.autojoinskyblock;

import com.killer560.hub.gui.tab.GeneralMainTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auto Join Skyblock. */
public final class AutoJoinSkyblockModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", GeneralMainTab::new);
        ctx.config(AutoJoinSkyblockConfig::load);
        AutoJoinSkyblockFeature.register();
    }
}
