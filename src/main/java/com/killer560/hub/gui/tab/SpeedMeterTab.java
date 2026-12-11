package com.killer560.hub.gui.tab;

import com.killer560.hub.speedmeter.SpeedMeterConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Speed Meter settings: the switch, the graph and the airtime line. See {@link com.killer560.hub.speedmeter.SpeedMeterFeature}. */
public class SpeedMeterTab extends BaseTab {

    public SpeedMeterTab() {
        super("Speed Meter");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        SpeedMeterConfig cfg = SpeedMeterConfig.getInstance();
        int y = contentY;
        if (masterClosed(widgets, "Speed Meter", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;
        widgets.add(onOffButton("Show Graph", cfg::isShowGraph, cfg::setShowGraph, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Show Airtime", cfg::isShowAirtime, cfg::setShowAirtime, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        return widgets;
    }
}
