package com.killer560.hub.qol;

import com.killer560.hub.gui.tab.RemindersTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Reminders. */
public final class RemindersModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", RemindersTab::new);
        ctx.config(RemindersConfig::load);
        RemindersFeature.register();
    }
}
