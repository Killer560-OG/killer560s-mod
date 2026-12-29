package com.killer560.hub.gui.tab;

import com.killer560.hub.banreport.BanReportConfig;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Home's Ban Reports section: a loud Auto Report Bans switch and a plain list of what is sent and what is taken out.
 * See {@code banreport/BanReportFeature}.
 */
public class BanReportTab extends BaseTab {

    public BanReportTab() {
        super("Ban Reports");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;

        BanReportConfig cfg = BanReportConfig.getInstance();
        widgets.add(SettingsButtonWidget.builder(switchText(cfg.isEnabled()), btn -> {
                    cfg.setEnabled(!cfg.isEnabled());
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 24;

        for (String line : LINES) {
            y = textLine(widgets, line, contentX, y, contentWidth);
        }
        return widgets;
    }

    /** What a report holds and what is taken out of it; kept to what {@code BanReportFeature.buildPayload} really sends. */
    public static final String[] LINES = {
            "§eIf you're ever banned, this sends killer560's staff:",
            "§7• the ban message, your Minecraft name and the mod version",
            "§7• the features you had on and their settings",
            "§7• this session's mod log",
            "§eTaken out first:",
            "§7• tokens, passwords and session IDs",
            "§7• other players' chat and the player names it knows",
            "§7• your IP and API keys"
    };

    /** "Auto Report Bans: ON" in bold green, or OFF in bold red, so the state is impossible to miss. */
    public static Component switchText(boolean on) {
        return Component.literal("§lAuto Report Bans: " + (on ? "§a§lON" : "§c§lOFF"));
    }
}
