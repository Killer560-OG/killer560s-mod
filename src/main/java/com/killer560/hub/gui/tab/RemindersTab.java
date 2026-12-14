package com.killer560.hub.gui.tab;

import com.killer560.hub.qol.RemindersConfig;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.qol.RemindersFeature;
import com.killer560.hub.qol.RemindersScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Reminders settings - see {@link RemindersFeature}. */
public class RemindersTab extends BaseTab {

    public RemindersTab() {
        super("Reminders");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        RemindersConfig cfg = RemindersConfig.getInstance();
        if (masterClosed(w, "Reminders", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, contentY, contentWidth)) {
            return w;
        }
        int y = contentY + 24;
        int half = (contentWidth - 4) / 2;
        w.add(onOffButton("Reminder Title", cfg::isTitle, cfg::setTitle, cfg::save, null, contentX, y, half, 18));
        w.add(onOffButton("Reminder Sound", cfg::isSound, cfg::setSound, cfg::save, null,
                contentX + half + 4, y, half, 18));
        y += 22;
        w.add(SettingsButtonWidget.builder(Component.literal("Open Reminders"), b -> {
            Minecraft client = Minecraft.getInstance();
            McCompat.setScreen(client, new RemindersScreen(McCompat.screen(client)));
        }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;
        w.add(onOffButton("Reminders HUD", cfg::isHud, cfg::setHud, cfg::save, requestRebuild, contentX, y, half, 18));
        if (cfg.isHud() || isSearchScan()) {
            w.add(SettingsButtonWidget.cycleEnum(() -> Component.literal("HUD Shows: " + cfg.getHudShows().label),
                    cfg::getHudShows, cfg::setHudShows, cfg::save).bounds(contentX + half + 4, y, half, 18).build());
        }
        return w;
    }
}
