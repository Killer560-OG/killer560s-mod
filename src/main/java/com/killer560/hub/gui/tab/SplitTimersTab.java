package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.splittimers.SplitTimersConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Split Timers settings, see {@link com.killer560.hub.splittimers.SplitTimersFeature}'s class doc for the boss-dialogue split points. */
public class SplitTimersTab extends BaseTab {

    public SplitTimersTab() {
        super("Split Timers");
    }

    /** Core Entry Times runs with the splits off only while Show With Splits Off is on (isCoreEntryActive). Several
     *  independent features side by side, so the card is ON while any is on (CLAUDE.md masterToggles rule). */
    @Override
    public java.util.List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(
            java.util.List<net.minecraft.client.gui.components.AbstractWidget> built) {
        com.killer560.hub.splittimers.SplitTimersConfig cfg = com.killer560.hub.splittimers.SplitTimersConfig.getInstance();
        return cfg.isCoreEntryWithoutSplits()
                ? switchRows(built, "Split Timers", "Core Entry Times")
                : switchRows(built, "Split Timers");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        SplitTimersConfig cfg = SplitTimersConfig.getInstance();

        widgets.add(onOffButton("Split Timers", cfg::isEnabled, cfg::setEnabled, cfg::save,
                requestRebuild, contentX, y, 220, 20));
        y += 26;

        if (!cfg.isEnabled() && !isSearchScan()) {
            // Core Entry can run with the splits off, so its rows stay reachable.
            coreEntryRows(widgets, cfg, contentX, y, contentWidth, requestRebuild);
            return widgets;
        }

        widgets.add(onOffButton("Announce In Chat", cfg::isAnnounceInChat, cfg::setAnnounceInChat, cfg::save,
                null, contentX, y, 220, 18));
        y += 24;

        // The layout is fixed: Blood Open, Watcher, Portal Entry, Boss Entry, a line, the boss phases and Boss, a line, Total and Lag. Only the "(lagless)" parentheses and the extra rows/blocks toggle.
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Split Layout", false));
        y += 14;
        widgets.add(onOffButton("Lagless Times", cfg::isLaglessTimes, cfg::setLaglessTimes, cfg::save,
                null, contentX, y, 160, 18));
        widgets.add(onOffButton("Watcher Move", cfg::isWatcherMoveSplit, cfg::setWatcherMoveSplit, cfg::save,
                null, contentX + 168, y, 160, 18));
        y += 26;

        // Legit: how the times count.
        widgets.add(SettingsButtonWidget.cycling(countingLabel(cfg), (btn, dir) -> {
                    cfg.setTickCounting(!cfg.isTickCountingRaw());
                    cfg.save();
                    btn.setMessage(countingLabel(cfg));
                }).bounds(contentX, y, 220, 18).build());
        y += 26;
        widgets.add(onOffButton("300 Score Split", cfg::isScore300Split, cfg::setScore300Split, cfg::save,
                null, contentX, y, 160, 18));
        widgets.add(onOffButton("Best Run Pace", cfg::isBestPace, cfg::setBestPace, cfg::save,
                null, contentX + 168, y, 160, 18));
        y += 22;
        widgets.add(onOffButton("300 Score On HUD", cfg::isScore300Hud, cfg::setScore300Hud, cfg::save,
                null, contentX, y, 160, 18));
        y += 26;

        y = coreEntryRows(widgets, cfg, contentX, y, contentWidth, requestRebuild);

        y = BloodRushSplitsRows.add(widgets, contentX, y, contentWidth, requestRebuild);

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "M7 Phase 5 Lines", false));
        y += 14;
        widgets.add(onOffButton("P5 Dragon Lines", cfg::isP5DragonLines, cfg::setP5DragonLines, cfg::save,
                null, contentX, y, 160, 18));
        widgets.add(onOffButton("P5 Relic Lines", cfg::isP5RelicLines, cfg::setP5RelicLines, cfg::save,
                null, contentX + 168, y, 160, 18));
        y += 22;
        widgets.add(SettingsButtonWidget.cycling(p5PosLabel(cfg), (btn, dir) -> {
                    cfg.setP5LinesRight(!cfg.isP5LinesRight());
                    cfg.save();
                    btn.setMessage(p5PosLabel(cfg));
                }).bounds(contentX, y, 220, 18).build());
        y += 26;

        hudTextRows(widgets, "split_timers", "", false, contentX, contentWidth);
        dependents(widgets, requestRebuild, "P5 Dragon Lines|P5 Relic Lines", "P5 Lines Position");
        return widgets;
    }

    /** Core entry times: time to enter core after terms finish. @return the y under them. */
    private static int coreEntryRows(List<AbstractWidget> widgets, SplitTimersConfig cfg, int contentX, int y,
                                     int contentWidth, Runnable requestRebuild) {
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Core Entry (F7/M7)", false));
        y += 14;
        widgets.add(onOffButton("Core Entry Times", cfg::isCoreEntryTimes, cfg::setCoreEntryTimes, cfg::save,
                requestRebuild, contentX, y, 220, 18));
        y += 22;
        if (cfg.isCoreEntryTimes() || isSearchScan()) {
            widgets.add(onOffButton("Show With Splits Off", cfg::isCoreEntryWithoutSplits, cfg::setCoreEntryWithoutSplits,
                    cfg::save, null, contentX, y, 220, 18));
            y += 22;
            widgets.add(onOffButton("Slowest To Chat", cfg::isCoreEntrySlowestChat, cfg::setCoreEntrySlowestChat,
                    cfg::save, null, contentX, y, 160, 18));
            widgets.add(onOffButton("Slowest To Party", cfg::isCoreEntrySlowestParty, cfg::setCoreEntrySlowestParty,
                    cfg::save, null, contentX + 168, y, 160, 18));
            y += 22;
            widgets.add(onOffButton("Only Slowest", cfg::isCoreEntryOnlySlowest, cfg::setCoreEntryOnlySlowest,
                    cfg::save, null, contentX, y, 220, 18));
            y += 22;
            // The slowest person into core and their time, at the very bottom; separate from the chat/party lines above, which stay chat-only.
            widgets.add(onOffButton("Slowest In HUD", cfg::isCoreEntrySlowestHud, cfg::setCoreEntrySlowestHud,
                    cfg::save, null, contentX, y, 220, 18));
            y += 22;
        }
        return y;
    }

    private static Component countingLabel(SplitTimersConfig cfg) {
        return Component.literal("Counting: §6" + (cfg.isTickCountingRaw() ? "Ticks (0.05s)" : "Every 0.01s"));
    }

    private static Component p5PosLabel(SplitTimersConfig cfg) {
        return Component.literal("P5 Lines Position: §6" + (cfg.isP5LinesRight() ? "Right" : "Below"));
    }
}
