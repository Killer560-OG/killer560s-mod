package com.killer560.hub.gui.tab;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.roomtimes.RoomTimesConfig;
import com.killer560.hub.roomtimes.RoomTimesScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Room Times: the switch, the list of all rooms, the HUD timer and the chat lines. */
public class RoomTimesTab extends BaseTab {

    public RoomTimesTab() {
        super("Room Times");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        RoomTimesConfig cfg = RoomTimesConfig.getInstance();
        if (masterClosed(widgets, "Room Times", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild, contentX, contentY, contentWidth)) {
            return widgets;
        }
        int y = contentY + 26;
        widgets.add(SettingsButtonWidget.builder(Component.literal("Open Room List"), btn -> {
            Minecraft client = Minecraft.getInstance();
            McCompat.setScreen(client, new RoomTimesScreen(McCompat.screen(client)));
        }).bounds(contentX, y, contentWidth, 20).build());
        y += 24;
        widgets.add(onOffButton("Show on HUD", cfg::isHud, cfg::setHud, cfg::save, null, contentX, y, contentWidth, 20));
        y += 24;
        widgets.add(onOffButton("New Best in Chat", cfg::isNewBest, cfg::setNewBest, cfg::save, null, contentX, y, contentWidth, 20));
        y += 24;
        widgets.add(onOffButton("Every Room in Chat", cfg::isEveryRoom, cfg::setEveryRoom, cfg::save, null, contentX, y, contentWidth, 20));
        return widgets;
    }
}
