package com.killer560.hub.craftcost;

import com.killer560.hub.gui.tab.CraftCostTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Craft Cost. */
public final class CraftCostModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", CraftCostTab::new);
        ctx.config(CraftCostConfig::load);
        CraftCost.register();
    }
}
