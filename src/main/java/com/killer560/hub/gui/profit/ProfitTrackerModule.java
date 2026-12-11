package com.killer560.hub.gui.profit;

import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Profit Tracker, registered at its old place in the boot (ModBoot). */
public final class ProfitTrackerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.card("Misc", com.killer560.hub.gui.tab.ProfitTrackerTab::new);
    }
}
