package com.killer560.hub.gui.tab;

import com.killer560.hub.qol.RemindersConfig;
import com.killer560.hub.qol.RemindersFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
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
        w.add(new StringWidget(contentX, y, contentWidth, 12,
                Component.literal("§7/remind <time> <note> (10m, 1h30m, 2d), /remind list, /remind clear"),
                Minecraft.getInstance().font));
        return w;
    }
}
