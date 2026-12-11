package com.killer560.hub.experiments;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoExperimentsTab;
import com.killer560.hub.gui.tab.ExperimentsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Experiments and Auto Experiments. */
public final class ExperimentsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ExperimentsFeature.register();
        ctx.config(ExperimentsConfig::load);
        ctx.card("Misc", ExperimentsTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Misc", AutoExperimentsTab::new);
        }
    }
}
