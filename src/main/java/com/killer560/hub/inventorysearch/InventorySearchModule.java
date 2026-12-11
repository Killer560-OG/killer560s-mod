package com.killer560.hub.inventorysearch;

import com.killer560.hub.gui.tab.InventorySearchTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Inventory Search. */
public final class InventorySearchModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", InventorySearchTab::new);
        ctx.config(com.killer560.hub.inventorysearch.InventorySearchConfig::load);
        InventorySearchFeature.register();
    }
}
