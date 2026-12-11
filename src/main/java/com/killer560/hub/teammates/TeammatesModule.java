package com.killer560.hub.teammates;

import com.killer560.hub.gui.tab.TeammatesTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Teammate Highlight. */
public final class TeammatesModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", TeammatesTab::new);
        ctx.config(TeammatesConfig::load);
        TeammatesFeature.register();
    }
}
