package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.lowball.LowballConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Lowball Calculator settings - see {@link com.killer560.hub.lowball.LowballCalc}. */
public class LowballCalcTab extends BaseTab {

    public LowballCalcTab() {
        super("Lowball Calculator");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        LowballConfig cfg = LowballConfig.getInstance();
        int y = contentY;
        if (masterClosed(widgets, "Lowball Calculator", cfg::isCalculator, cfg::setCalculator, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;
        widgets.add(SettingsButtonWidget.cycling(Component.literal("Value From: " + cfg.getBasis().label), (btn, dir) -> {
                    cfg.setBasis(SettingsButtonWidget.step(cfg.getBasis(), dir));
                    cfg.save();
                    btn.setMessage(Component.literal("Value From: " + cfg.getBasis().label));
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;
        widgets.add(valueSlider(contentX, y, contentWidth, "Low Offer", "%", LowballConfig.MIN_PERCENT, LowballConfig.MAX_PERCENT,
                1, 0, cfg::getLowPercent, v -> cfg.setLowPercent((int) Math.round(v)), cfg::save));
        y += 22;
        widgets.add(valueSlider(contentX, y, contentWidth, "High Offer", "%", LowballConfig.MIN_PERCENT, LowballConfig.MAX_PERCENT,
                1, 0, cfg::getHighPercent, v -> cfg.setHighPercent((int) Math.round(v)), cfg::save));
        y += 22;
        widgets.add(onOffButton("Tooltip Line", cfg::isTooltipLine, cfg::setTooltipLine, cfg::save, null, contentX, y,
                contentWidth, 18));
        return widgets;
    }
}
