package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.partycommands.PartyCommandsConfig;
import com.killer560.hub.partycommands.PartyCommandsConfig.Channel;
import com.killer560.hub.partycommands.PartyCommandsConfig.Command;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/**
 * Party Commands, three sections: the master toggle (replies go out at once), Chats (one toggle per {@link Channel} that may trigger
 * a command) and Commands (one toggle each, Reinvite with its delay under it). Everything lives in {@link PartyCommandsConfig},
 * whose class doc says how older settings were carried over.
 */
public class PartyCommandsTab extends BaseTab {

    public PartyCommandsTab() {
        super("Party Commands");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        PartyCommandsConfig cfg = PartyCommandsConfig.getInstance();
        int y = contentY;
        int gap = 8;
        int colW = (contentWidth - gap) / 2;
        int colAX = contentX;
        int colBX = contentX + colW + gap;

        // 1. the general toggle
        if (masterClosed(widgets, "Party Commands", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;


        // 2. which chats can use them
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Chats", false));
        y += 16;
        boolean left = true;
        for (Channel channel : Channel.values()) {
            String label = channel.label();
            widgets.add(SettingsButtonWidget.builder(onOff(label, cfg.isChannelOn(channel)), btn -> {
                        cfg.setChannelOn(channel, !cfg.isChannelOn(channel));
                        cfg.save();
                        btn.setMessage(onOff(label, cfg.isChannelOn(channel)));
                    }).bounds(left ? colAX : colBX, y, colW, 18).build());
            if (!left) {
                y += 22;
            }
            left = !left;
        }
        y = left ? y + 6 : y + 28;

        // 3. the commands
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Commands", false));
        y += 16;
        left = true;
        for (Command command : Command.values()) {
            String label = command.label();
            widgets.add(SettingsButtonWidget.builder(onOff(label, cfg.isOn(command)), btn -> {
                        cfg.setOn(command, !cfg.isOn(command));
                        cfg.save();
                        btn.setMessage(onOff(label, cfg.isOn(command)));
                    }).bounds(left ? colAX : colBX, y, colW, 18).build());
            if (command == Command.REINVITE) {
                // The delay gets the next line and the grid starts again under it: a narrow drawer stacks each line, so a
                // command beside Reinvite would come between the two.
                y += 22;
                widgets.add(valueSlider(contentX, y, contentWidth, "Reinv Delay", " s", PartyCommandsConfig.MIN_REINV,
                        PartyCommandsConfig.MAX_REINV, 1, 0, cfg::getReinvDelay, v -> cfg.setReinvDelay((int) v), cfg::save));
                left = false;
            }
            if (!left) {
                y += 22;
            }
            left = !left;
        }
        dependents(widgets, requestRebuild, "Reinvite", "Reinv Delay");
        return widgets;
    }
}
