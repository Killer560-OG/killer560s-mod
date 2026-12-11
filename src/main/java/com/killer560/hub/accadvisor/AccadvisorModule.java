package com.killer560.hub.accadvisor;

import com.killer560.hub.gui.tab.AccessoryAdvisorTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Accessory Advisor. */
public final class AccadvisorModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", AccessoryAdvisorTab::new);
        AccessoryAdvisor.register();
    }
}
