package com.killer560.hub.inventoryequipment;

import com.killer560.hub.gui.tab.InventoryEquipmentTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Inventory Equipment: the equipment column beside the inventory, read from Armor HUD's cache. */
public final class InventoryEquipmentModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", InventoryEquipmentTab::new);
        ctx.config(InventoryEquipmentConfig::load);
        InventoryEquipmentFeature.register();
    }
}
