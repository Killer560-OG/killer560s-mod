package com.killer560.hub.terminatorclicker;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.TerminatorClickerTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Terminator Clicker. */
public final class TerminatorClickerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            TerminatorClickerFeature.register();
        }
        ctx.config(TerminatorClickerConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", TerminatorClickerTab::new);
        }
    }
}
