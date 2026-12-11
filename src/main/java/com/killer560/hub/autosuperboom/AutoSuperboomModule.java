package com.killer560.hub.autosuperboom;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoSuperboomTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auto Superboom. */
public final class AutoSuperboomModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        AutoSuperboomFeature.register();
        ctx.config(AutoSuperboomConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoSuperboomTab::new);
        }
    }
}
