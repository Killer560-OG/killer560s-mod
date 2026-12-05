package com.killer560.hub.gui.tab;

import com.killer560.hub.experiments.ExperimentsConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Experimentation Table SOLVER settings (the legit half) - see {@link com.killer560.hub.experiments.ExperimentsFeature}. The
 *  auto-clicking half is {@link AutoExperimentsTab}; see {@link ExperimentsConfig} for the fix-up of a pre-split "enabled: false" file. */
public class ExperimentsTab extends BaseTab {

    public ExperimentsTab() {
        super("Experiments");
    }

    private static final int GAP = 6;

    /** ON while any of its features is, OFF only when all are: the Experiment Solver and the Profit Tracker are separate features. */
    @Override
    public List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Experiment Solver Enabled", "Profit Tracker");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        ExperimentsConfig cfg = ExperimentsConfig.getInstance();

        widgets.add(SettingsButtonWidget.builder(enabledText(), btn -> {
                    ExperimentsConfig c = ExperimentsConfig.getInstance();
                    c.setEnabled(!c.isEnabled());
                    c.save();
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 24;

        // The master toggle hides what it governs rather than showing it inert; click protection is solver-only, so it goes with the solver.
        if (cfg.isEnabled()) {
            widgets.add(SettingsButtonWidget.builder(clickProtectionText(), btn -> {
                        ExperimentsConfig c = ExperimentsConfig.getInstance();
                        c.setClickProtectionEnabled(!c.isClickProtectionEnabled());
                        c.save();
                        btn.setMessage(clickProtectionText());
                    }).bounds(contentX, y, contentWidth, 20).build());
            y += 24;
        }

        // A client-side chat message when the lore-based max-clicks threshold is reached (ExperimentsFeature#maybeNotifyMaxClicksReached).
        // Fires with the solver, the automation or both, so it is shown unconditionally.
        widgets.add(SettingsButtonWidget.builder(notifyMaxClicksText(), btn -> {
                    ExperimentsConfig c = ExperimentsConfig.getInstance();
                    c.setNotifyMaxClicksReached(!c.isNotifyMaxClicksReached());
                    c.save();
                    btn.setMessage(notifyMaxClicksText());
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 24;

        // Superpairs Overview HUD: found rewards and powerups, undiscovered pairs and powerups.
        widgets.add(SettingsButtonWidget.builder(superpairsHudText(), btn -> {
                    ExperimentsConfig c = ExperimentsConfig.getInstance();
                    c.setSuperpairsHudEnabled(!c.isSuperpairsHudEnabled());
                    c.save();
                    btn.setMessage(superpairsHudText());
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 28;

        // The profit tracker is independent of the solver (it only reads claimed rewards), so it stays
        // reachable with the solver itself switched off.
        addProfitTrackerSection(widgets, contentX, y, contentWidth, requestRebuild);
        return widgets;
    }

    /** Experimentation Table profit tracker: the on/off toggle and, beside it, the button that opens {@code /profit}, where the
     *  totals and the (scoped, red-confirm) reset live. */
    private static int addProfitTrackerSection(List<AbstractWidget> widgets, int contentX, int y, int contentWidth,
            Runnable requestRebuild) {
        int half = (contentWidth - GAP) / 2;
        widgets.add(SettingsButtonWidget.builder(profitTrackerText(), btn -> {
                    ExperimentsConfig c = ExperimentsConfig.getInstance();
                    c.setProfitTrackerEnabled(!c.isProfitTrackerEnabled());
                    c.save();
                    requestRebuild.run();
                }).bounds(contentX, y, half, 20).build());
        widgets.add(SettingsButtonWidget.builder(Component.literal("Open /profit"), btn ->
                com.killer560.hub.compat.McCompat.setScreen(Minecraft.getInstance(),
                        new com.killer560.hub.gui.profit.ProfitHubScreen(
                                com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance()))))
                .bounds(contentX + half + GAP, y, half, 20).build());
        y += 24;
        if (ExperimentsConfig.getInstance().isProfitTrackerEnabled()) {
            // Shared by every profit tracker: whose profit, and whether mod profiles share it.
            y = com.killer560.hub.gui.profit.ProfitScopeBar.settingsRows(widgets, contentX, y, contentWidth);
        }
        // ONE Theme for all of Experiments: the profit screen and the Start button both follow it.
        widgets.add(com.killer560.hub.gui.ScreenThemes.button("profit", contentX, y, contentWidth, 18));
        y += 22;
        return y;
    }

    private static Component profitTrackerText() {
        return Component.literal("Profit Tracker: "
                + (ExperimentsConfig.getInstance().isProfitTrackerEnabled() ? "§aON" : "§cOFF"));
    }

    /** Unchanged on purpose: its hover description in {@code SettingTooltipsData} is keyed off this text. It means only the solver. */
    private static Component enabledText() {
        return Component.literal("Experiment Solver Enabled: "
                + (ExperimentsConfig.getInstance().isEnabled() ? "§aON" : "§cOFF"));
    }

    /** Solver-side only: it has no effect while the automation is running, which never routes real clicks
     *  through the misclick-protection check (see {@code ExperimentsFeature#shouldBlockManualMisclick}). */
    private static Component clickProtectionText() {
        ExperimentsConfig cfg = ExperimentsConfig.getInstance();
        return Component.literal("Click Protection: " + (cfg.isClickProtectionEnabled() ? "§aON" : "§cOFF"));
    }

    /** Fires for the solver and for the automation alike. */
    private static Component superpairsHudText() {
        return Component.literal("Superpairs Overview: "
                + (ExperimentsConfig.getInstance().isSuperpairsHudEnabled() ? "§aON" : "§cOFF"));
    }

    private static Component notifyMaxClicksText() {
        ExperimentsConfig cfg = ExperimentsConfig.getInstance();
        return Component.literal("Notify Max Clicks Reached: " + (cfg.isNotifyMaxClicksReached() ? "§aON" : "§cOFF"));
    }
}
