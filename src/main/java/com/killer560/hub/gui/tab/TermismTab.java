package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.termism.TermismConfig;
import com.killer560.hub.termism.TermismMenuScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/** Opens {@link TermismMenuScreen}, the practice mode. {@code /termism} (registered in Killer560ModClient) opens the same screen directly. */
public class TermismTab extends BaseTab {

    public TermismTab() {
        super("Termism");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;

        widgets.add(onOffButton("Termism", TermismConfig::isEnabled, TermismConfig::setEnabled, TermismConfig::save,
                requestRebuild, contentX, y, 220, 20));
        y += 24;
        if (!TermismConfig.isEnabled() && !isSearchScan()) {
            return widgets;
        }
        widgets.add(SettingsButtonWidget.builder(Component.literal("Open Termism"), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new TermismMenuScreen(McCompat.screen(client)));
                }).bounds(contentX, y, 220, 20).build());
        com.killer560.hub.gui.ScreenThemes.append(widgets, com.killer560.hub.termism.TermismMenuScreen.THEME_ID,
                contentX, contentWidth, y);

        return widgets;
    }
}
