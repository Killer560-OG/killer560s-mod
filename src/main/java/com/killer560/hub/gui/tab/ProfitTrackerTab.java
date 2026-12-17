package com.killer560.hub.gui.tab;

import com.killer560.hub.experiments.ExperimentsConfig;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Owns {@code /profit}: the Experimentation Table Profit switch, the hub button and the rows every profit tracker shares. */
public class ProfitTrackerTab extends BaseTab {

    private static final int GAP = 6;

    public ProfitTrackerTab() {
        super("Profit Tracker");
    }

    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return List.of(); // no card switch: the other rows work with Experimentation Table Profit off
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int half = (contentWidth - GAP) / 2;
        int y = contentY;
        if (com.killer560.hub.modules.Modules.installed("experiments")) {
            ExperimentsConfig cfg = ExperimentsConfig.getInstance();
            widgets.add(onOffButton("Experimentation Table Profit", cfg::isProfitTrackerEnabled, cfg::setProfitTrackerEnabled,
                    cfg::save, null, contentX, y, half, 20));
        }
        widgets.add(SettingsButtonWidget.builder(Component.literal("Open /profit"), btn ->
                com.killer560.hub.compat.McCompat.setScreen(Minecraft.getInstance(),
                        new com.killer560.hub.gui.profit.ProfitHubScreen(
                                com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance()))))
                .bounds(contentX + half + GAP, y, half, 20).build());
        y += 24;
        y = com.killer560.hub.gui.profit.ProfitScopeBar.settingsRows(widgets, contentX, y, contentWidth);
        widgets.add(com.killer560.hub.gui.ScreenThemes.button("profit", contentX, y, contentWidth, 18));
        return widgets;
    }
}
