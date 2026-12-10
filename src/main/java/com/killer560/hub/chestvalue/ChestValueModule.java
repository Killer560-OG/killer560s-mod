package com.killer560.hub.chestvalue;

import com.killer560.hub.gui.tab.ChestValueTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Chest Value. */
public final class ChestValueModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", ChestValueTab::new);
        ctx.config(ChestValueConfig::load);
        ChestValue.register();
    }
}
