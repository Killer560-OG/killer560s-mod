package com.killer560.hub.arrowalign;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.ArrowAlignTab;
import com.killer560.hub.gui.tab.AutoArrowAlignTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Arrow Align solver, and its auto on the cheat build. */
public final class ArrowAlignModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", ArrowAlignTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoArrowAlignTab::new);
        }
        ctx.config(ArrowAlignConfig::load);
        com.killer560.hub.arrowalign.ArrowAlignFeature.register();
    }
}
