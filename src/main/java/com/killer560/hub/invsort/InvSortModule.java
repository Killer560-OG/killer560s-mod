package com.killer560.hub.invsort;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.InventorySorterTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Inventory Sorter (card on the cheat build only). */
public final class InvSortModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Items", InventorySorterTab::new);
            InventoryLayoutStore.preload();
        }
        ctx.config(com.killer560.hub.invsort.InventorySorterConfig::load);
        InventorySorterExecutor.register();
        InvSortDump.register();
        InventorySorterCommands.register();
        ctx.derived(InventoryLayoutStore::reload);
    }
}
