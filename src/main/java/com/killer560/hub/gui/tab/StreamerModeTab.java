package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.streamer.StreamerMode;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Streamer Mode settings (cheat build only). Turned on and off with {@code /streamer}; this tab shows the same switch and
 *  picks the option that applies while it is on. */
public class StreamerModeTab extends BaseTab {

    public StreamerModeTab() {
        super("Streamer Mode");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    /** While on, this card is hidden with the other cheat cards, so the option can only be picked while off. */
    @Override
    public boolean liveWhileOff() {
        return true;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        boolean on = StreamerMode.active();

        widgets.add(SettingsButtonWidget.builder(onOff("Streamer Mode", on), btn -> {
                    StreamerMode.toggle();
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 26;

        widgets.add(SettingsButtonWidget.cycling(Component.literal("Option: " + StreamerMode.option().label), (btn, dir) -> {
                    StreamerMode.setOption(SettingsButtonWidget.step(StreamerMode.option(), dir));
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 18).build());
        dependents(widgets, requestRebuild, "Streamer Mode", on, "*");
        return widgets;
    }
}
