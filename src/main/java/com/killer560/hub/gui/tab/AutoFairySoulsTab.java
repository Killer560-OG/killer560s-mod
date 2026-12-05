package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.pathfinding.AutoSoulRunner;
import com.killer560.hub.pathfinding.PathfindingConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Auto Fairy Souls: walks to and collects every unfound Fairy Soul. Cheat build only. The tab's switch IS the feature;
 * Auto Walk and Auto Click are plain rows under it (both ON by default) that do nothing unless a run is going, so the card
 * stands for the feature switch alone.
 */
public class AutoFairySoulsTab extends BaseTab implements KeyCaptureTab {

    private boolean capturingResumeKey = false;

    public AutoFairySoulsTab() {
        super("Auto Fairy Souls");
    }

    /** Only added to its category behind {@code BuildVariant.CHEAT_FEATURES_ENABLED} - red title. */
    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return widgets;
        }
        PathfindingConfig cfg = PathfindingConfig.getInstance();
        int y = contentY;
        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2bX = contentX + col2W + gap;

        widgets.add(SettingsButtonWidget.builder(onOff("Auto Fairy Souls", cfg.isAutoSoulsRaw()), btn -> {
                    cfg.setAutoSouls(!cfg.isAutoSoulsRaw());
                    cfg.save();
                    if (!cfg.isAutoSoulsRaw()) {
                        AutoSoulRunner.stop("Auto Fairy Souls turned off", true);
                    }
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 26;
        if (!cfg.isAutoSoulsRaw() && !isSearchScan()) {
            return widgets;
        }
        widgets.add(onOffButton("Auto Walk", cfg::isAutoWalkRaw, cfg::setAutoWalk, cfg::save,
                null, contentX, y, col2W, 18));
        widgets.add(onOffButton("Auto Click", cfg::isAutoCollect, cfg::setAutoCollect, cfg::save,
                null, col2bX, y, col2W, 18));
        y += 20;
        widgets.add(SettingsButtonWidget.cycleEnum(() -> autoModeText(cfg), cfg::getAutoMode, cfg::setAutoMode, cfg::save).bounds(contentX, y, contentWidth, 18).build());
        y += 20;
        widgets.add(onOffButton("Sprint", cfg::isAutoSprint, cfg::setAutoSprint, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 20;
        // Freecam as an option, and getting unstuck (e.g. /hub and pathfinding back to the island).
        widgets.add(onOffButton("Free Camera", cfg::isFreecam, cfg::setFreecam, cfg::save,
                null, contentX, y, col2W, 18));
        widgets.add(onOffButton("Warp When Stuck", cfg::isWarpWhenStuck, cfg::setWarpWhenStuck, cfg::save,
                null, col2bX, y, col2W, 18));
        y += 20;
        widgets.add(SettingsButtonWidget.builder(capturingResumeKey
                        ? Component.literal("Press any key...") : resumeKeyText(cfg), btn -> {
                    capturingResumeKey = true;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(contentX, y, contentWidth, 18).build());
        // No Start/Stop button: the Start/Stop key starts it.
        return widgets;
    }

    private static Component autoModeText(PathfindingConfig cfg) {
        return Component.literal("Auto Mode: §6" + cfg.getAutoMode().label);
    }

    private static Component resumeKeyText(PathfindingConfig cfg) {
        int code = cfg.getResumeKeyCode();
        String name = com.killer560.hub.util.KeyUtil.bindDisplayName(code);
        return Component.literal("Start/Stop Key: §6" + name);
    }

    @Override
    public boolean isListeningForKey() {
        return capturingResumeKey;
    }

    @Override
    public void cancelKeyCapture() {
        capturingResumeKey = false;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        if (!capturingResumeKey) {
            return;
        }
        PathfindingConfig cfg = PathfindingConfig.getInstance();
        cfg.setResumeKeyCode(keyCode == com.killer560.hub.util.Keys.ESCAPE ? -1 : keyCode);
        cfg.save();
        capturingResumeKey = false;
    }
}
