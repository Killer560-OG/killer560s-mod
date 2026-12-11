package com.killer560.hub.slotbinds;

import com.killer560.hub.gui.tab.SlotBindsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Slot Binds. */
public final class SlotBindsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", SlotBindsTab::new);
        ctx.config(com.killer560.hub.slotbinds.SlotBindsConfig::load);
        SlotBindsFeature.register();
    }
}
