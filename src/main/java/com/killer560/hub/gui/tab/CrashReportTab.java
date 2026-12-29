package com.killer560.hub.gui.tab;

import com.killer560.hub.crashreport.CrashReportConfig;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Home's Crash Reports section: the same loud switch as Auto Report Bans, whether his name may go on a report, and what is sent
 * and what is taken out. See {@code crashreport/CrashReportFeature}.
 */
public class CrashReportTab extends BaseTab {

    public CrashReportTab() {
        super("Crash Reports");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;

        CrashReportConfig cfg = CrashReportConfig.getInstance();
        widgets.add(SettingsButtonWidget.builder(switchText(cfg.isEnabled()), btn -> {
                    cfg.setEnabled(!cfg.isEnabled());
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 24;
        widgets.add(onOffButton("Include My Minecraft Name", cfg::isShareName, cfg::setShareName, cfg::save, requestRebuild,
                contentX, y, contentWidth, 20));
        y += 24;
        if (cfg.isShareName() || isSearchScan()) {
            widgets.add(onOffButton("Include My Discord", cfg::isShareDiscord, cfg::setShareDiscord, cfg::save, null,
                    contentX, y, contentWidth, 20));
            y += 24;
        }

        for (String line : LINES) {
            y = textLine(widgets, line, contentX, y, contentWidth);
        }
        dependents(widgets, requestRebuild, "Auto Crash Reports", cfg.isEnabled(), "Include My Minecraft Name", "Include My Discord");
        return widgets;
    }

    /** What a report holds and what is taken out of it; kept to what {@code CrashReportFeature.buildPayload} really sends. */
    public static final String[] LINES = {
            "§eIf the game crashes, this sends killer560's staff:",
            "§7• the crash report",
            "§7• mod version, your other mods and features on",
            "§7• your Minecraft name and linked Discord, unless turned off above",
            "§eTaken out first:",
            "§7• tokens, keys and your IP",
            "§7• server addresses and the player names it knows"
    };

    /** "Auto Crash Reports: ON" in bold green, or OFF in bold red. */
    public static Component switchText(boolean on) {
        return Component.literal("§lAuto Crash Reports: " + (on ? "§a§lON" : "§c§lOFF"));
    }
}
