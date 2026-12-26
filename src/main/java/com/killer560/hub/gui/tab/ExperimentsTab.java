package com.killer560.hub.gui.tab;

import com.killer560.hub.experiments.ExperimentsConfig;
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
        if (cfg.isEnabled() || isSearchScan()) {
            widgets.add(SettingsButtonWidget.builder(clickProtectionText(), btn -> {
                        ExperimentsConfig c = ExperimentsConfig.getInstance();
                        c.setClickProtectionEnabled(!c.isClickProtectionEnabled());
                        c.save();
                        btn.setMessage(clickProtectionText());
                    }).bounds(contentX, y, contentWidth, 20).build());
            y += 24;
        }

        y = SlotStyleRows.add(widgets, com.killer560.hub.util.SlotHighlights.Layer.EXPERIMENT, contentX, y, contentWidth);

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
        dependents(widgets, requestRebuild, "Experiment Solver Enabled", com.killer560.hub.experiments.ExperimentsConfig.getInstance().isEnabled() || com.killer560.hub.experiments.ExperimentsConfig.getInstance().isAutonomousMode(), "Notify*", "Slot Highlight Style");
        return widgets;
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
