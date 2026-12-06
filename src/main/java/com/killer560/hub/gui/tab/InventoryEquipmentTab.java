package com.killer560.hub.gui.tab;

import com.killer560.hub.inventoryequipment.InventoryEquipmentConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Inventory Equipment settings - see {@link com.killer560.hub.inventoryequipment.InventoryEquipmentFeature}. */
public class InventoryEquipmentTab extends BaseTab {

    public InventoryEquipmentTab() {
        super("Inventory Equipment");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        InventoryEquipmentConfig cfg = InventoryEquipmentConfig.getInstance();
        masterClosed(widgets, "Inventory Equipment", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, contentY, contentWidth);
        return widgets;
    }
}
