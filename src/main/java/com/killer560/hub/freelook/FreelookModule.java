package com.killer560.hub.freelook;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.FreelookTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Freelook's registration point (cheat build only): its feature, config reload, menu card and texts. */
public final class FreelookModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.config(FreelookConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            FreelookFeature.register();
            ctx.card("Misc", FreelookTab::new);
        }
        ctx.blurb("FreelookTab", "F5 rear view; hold a key to pan.");
    }
}
