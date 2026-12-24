package com.killer560.hub.gui.tab;

import com.killer560.hub.carrytracker.CarryScreen;
import com.killer560.hub.carrytracker.CarryTrackerConfig;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Carry Tracker: the switch, the menu {@code /carry} opens, its HUD and alert switches, and Remove When Done. */
public class CarryTrackerTab extends BaseTab {

    public CarryTrackerTab() {
        super("Carry Tracker");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        CarryTrackerConfig cfg = CarryTrackerConfig.getInstance();
        if (masterClosed(widgets, "Carry Tracker", cfg::getEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild, contentX, contentY, contentWidth)) {
            return widgets;
        }
        int y = contentY + 26;
        widgets.add(SettingsButtonWidget.builder(Component.literal("Open Carry Menu"), btn -> {
            Minecraft client = Minecraft.getInstance();
            McCompat.setScreen(client, new CarryScreen(McCompat.screen(client)));
        }).bounds(contentX, y, contentWidth, 20).build());
        y += 24;
        widgets.add(onOffButton("Show on HUD", cfg::isHud, cfg::setHud, cfg::save, null, contentX, y, contentWidth, 20));
        y += 24;
        widgets.add(onOffButton("Finished Alert", cfg::isFinishedAlert, cfg::setFinishedAlert, cfg::save, null, contentX, y, contentWidth, 20));
        y += 24;
        widgets.add(onOffButton("Remove When Done", cfg::isRemoveWhenDone, cfg::setRemoveWhenDone, cfg::save, null, contentX, y, contentWidth, 20));
        return widgets;
    }
}
