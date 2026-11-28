package com.killer560.hub.gui.tab;

import com.killer560.hub.gardenplotmenu.GardenPlotMenuConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Garden Plot Menu settings - see {@link com.killer560.hub.gardenplotmenu.GardenPlotMenu}: just the switch. */
public class GardenPlotMenuTab extends BaseTab {

    public GardenPlotMenuTab() {
        super("Garden Plot Menu");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        GardenPlotMenuConfig cfg = GardenPlotMenuConfig.getInstance();
        masterClosed(widgets, "Garden Plot Menu", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, contentY, contentWidth);
        return widgets;
    }
}
