package com.killer560.hub.inventoryhud;

import com.killer560.hub.gui.tab.InventoryHudTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Inventory HUD. */
public final class InventoryHudModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", InventoryHudTab::new);
        ctx.config(InventoryHudConfig::load);
        InventoryHudFeature.register();
        HudElementRegistry.register(InventoryHudFeature.InventoryHudElement.INSTANCE);
    }
}
