package com.killer560.hub.gui.tab;

import com.killer560.hub.itemcompare.ItemCompareConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Item Compare (see {@code ItemCompareFeature}): a tooltip section comparing armor and weapon stats with what you wear or hold. Ships OFF. */
public class ItemCompareTab extends BaseTab {

    public ItemCompareTab() {
        super("Item Compare");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        ItemCompareConfig cfg = ItemCompareConfig.getInstance();
        masterClosed(widgets, "Item Compare", cfg::getEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild, contentX, contentY, contentWidth);
        return widgets;
    }
}
