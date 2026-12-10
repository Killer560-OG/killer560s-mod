package com.killer560.hub.autosprint;

import com.killer560.hub.gui.tab.AutoSprintTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auto Sprint (mixin driven). */
public final class AutoSprintModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", AutoSprintTab::new);
        ctx.config(AutoSprintConfig::load);
    }
}
