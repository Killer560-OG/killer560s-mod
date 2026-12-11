package com.killer560.hub.inventorytheme;

import com.killer560.hub.gui.tab.InventoryThemeTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Inventory Theme. */
public final class InventoryThemeModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", InventoryThemeTab::new);
        ctx.config(com.killer560.hub.inventorytheme.InventoryThemeConfig::load);
        InventoryThemeFeature.register();
        HotbarTheme.register();
    }
}
