package com.killer560.hub.gui.tab;

import com.killer560.hub.accadvisor.AccessoryAdvisor;
import com.killer560.hub.accadvisor.AccessoryAdvisorConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Accessory Advisor settings - see {@link com.killer560.hub.accadvisor.AccessoryAdvisor}: the switch and how
 *  many rows the panel shows. The mode and the other choices are buttons on the panel in the bag. */
public class AccessoryAdvisorTab extends BaseTab {

    public AccessoryAdvisorTab() {
        super("Accessory Advisor");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        AccessoryAdvisorConfig cfg = AccessoryAdvisorConfig.getInstance();

        if (masterClosed(widgets, "Accessory Advisor", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        widgets.add(valueSlider(contentX, y, contentWidth, "Rows", "", AccessoryAdvisorConfig.MIN_ROWS,
                AccessoryAdvisorConfig.MAX_ROWS, 1, 0, cfg::getRows, v -> cfg.setRows((int) Math.round(v)), cfg::save));
        return widgets;
    }

    @Override
    public List<String> hudElementIds() {
        return List.of(AccessoryAdvisor.ELEMENT_ID);
    }
}
