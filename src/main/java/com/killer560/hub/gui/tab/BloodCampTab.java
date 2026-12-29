package com.killer560.hub.gui.tab;

import com.killer560.hub.bloodcamp.BloodCampConfig;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Blood Camp settings; see {@link com.killer560.hub.bloodcamp.BloodCampFeature}'s class doc for the mechanic. Every label
 *  reads a {@code ...Raw} getter: the gated getters are false outside Skyblock, so rows would show OFF and a click would
 *  write true whatever was saved. */
public class BloodCampTab extends BaseTab {

    public BloodCampTab() {
        super("Blood Camp");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        BloodCampConfig cfg = BloodCampConfig.getInstance();
        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2aX = contentX;
        int col2bX = contentX + col2W + gap;

        if (masterClosed(widgets, "Blood Camp", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        widgets.add(onOffButton("Show Overlay", cfg::getShowOverlayRaw, cfg::setShowOverlay, cfg::save,
                requestRebuild, col2aX, y, col2W, 18));

        widgets.add(onOffButton("Kill Popup", cfg::getKillPopupRaw, cfg::setKillPopup, cfg::save,
                requestRebuild, col2bX, y, col2W, 18));
        y += 22;

        if (cfg.getKillPopupRaw() || isSearchScan()) {
            double leadNorm = cfg.getKillPopupLeadTicks() / (double) BloodCampConfig.MAX_KILL_POPUP_LEAD_TICKS;
            widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18,
                    Component.literal("Kill Popup Lead: " + cfg.getKillPopupLeadTicks() + " ticks"), leadNorm) {
                @Override
                protected void updateMessage() {
                    setMessage(Component.literal("Kill Popup Lead: " + cfg.getKillPopupLeadTicks() + " ticks"));
                }

                @Override
                protected void applyValue() {
                    cfg.setKillPopupLeadTicks((int) Math.round(this.value * BloodCampConfig.MAX_KILL_POPUP_LEAD_TICKS));
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += 22;
        }

        if (cfg.getShowOverlayRaw() || isSearchScan()) {
            float minScale = BloodCampConfig.MIN_TIMER_TEXT_SCALE;
            float maxScale = BloodCampConfig.MAX_TIMER_TEXT_SCALE;
            widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, timerScaleText(cfg),
                    (cfg.getTimerTextScale() - minScale) / (maxScale - minScale)) {
                @Override
                protected void updateMessage() {
                    setMessage(timerScaleText(cfg));
                }

                @Override
                protected void applyValue() {
                    // tenths, the precision the label shows (so the knob stops on each one)
                    cfg.setTimerTextScale(Math.round((minScale + (float) this.value * (maxScale - minScale)) * 10f) / 10f);
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += 22;
            y = BoxStyleRows.add(widgets, com.killer560.hub.util.BoxStyles.BLOOD_CAMP, contentX, y, contentWidth);

            // A color for Blood Camp's text (the countdown on each box); white by default.
            widgets.add(SettingsButtonWidget.builder(
                    com.killer560.hub.gui.ColorSwatch.label("Timer Text Color", cfg.getTimerTextColor()), btn -> {
                        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                        com.killer560.hub.compat.McCompat.setScreen(mc, new com.killer560.hub.gui.ColorPickerScreen(
                                com.killer560.hub.compat.McCompat.screen(mc), "Timer Text Color", cfg.getTimerTextColor(),
                                BloodCampConfig.DEFAULT_TIMER_TEXT_COLOR, argb -> {
                            cfg.setTimerTextColor(argb);
                            cfg.save();
                        }));
                    }).bounds(contentX, y, contentWidth, 18).build());
            y += 22;

            widgets.add(onOffButton("Spawn Line", cfg::getSpawnLineRaw, cfg::setSpawnLine, cfg::save,
                    requestRebuild, contentX, y, contentWidth, 18));
            y += 22;

            if (cfg.getSpawnLineRaw() || isSearchScan()) {
                float minW = BloodCampConfig.MIN_SPAWN_LINE_WIDTH;
                float maxW = BloodCampConfig.MAX_SPAWN_LINE_WIDTH;
                widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, spawnLineWidthText(cfg),
                        (cfg.getSpawnLineWidth() - minW) / (maxW - minW)) {
                    @Override
                    protected void updateMessage() {
                        setMessage(spawnLineWidthText(cfg));
                    }

                    @Override
                    protected void applyValue() {
                        cfg.setSpawnLineWidth(minW + (float) this.value * (maxW - minW));
                        saveOnRelease(() -> cfg.save());
                    }
                });
                y += 22;
            }
        }

        // Blood Camp Stats: mobs left, mob ticks alive, camp lag, and the end-of-run party message.
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Blood Camp Stats", false));
        y += 16;
        widgets.add(onOffButton("Mobs Left HUD", cfg::isHudMobsLeft, cfg::setHudMobsLeft, cfg::save,
                null, col2aX, y, col2W, 18));
        widgets.add(onOffButton("Mob Ticks HUD", cfg::isHudMobTicks, cfg::setHudMobTicks, cfg::save,
                null, col2bX, y, col2W, 18));
        y += 22;
        widgets.add(onOffButton("Camp Lag HUD", cfg::isHudCampLag, cfg::setHudCampLag, cfg::save,
                null, col2aX, y, col2W, 18));
        widgets.add(onOffButton("Predict End Camp Time", cfg::isPredictEnd, cfg::setPredictEnd, cfg::save,
                null, col2bX, y, col2W, 18));
        y += 22;
        widgets.add(onOffButton("Party Message", cfg::isPartyMessage, cfg::setPartyMessage, cfg::save,
                requestRebuild, col2aX, y, col2W, 18));
        y += 22;
        if (cfg.isPartyMessage() || isSearchScan()) {
            widgets.add(onOffButton("Send For Any Class", cfg::isPartyMessageAnyClass, cfg::setPartyMessageAnyClass, cfg::save,
                    null, col2aX, y, col2W, 18));
            widgets.add(onOffButton("Include Camp Lag", cfg::isPartyMessageLag, cfg::setPartyMessageLag, cfg::save,
                    null, col2bX, y, col2W, 18));
            y += 22;
        }
        y += 4;

        // Kill Sound: one sound, on the tick the trigger bot hits to kill a mob. The old Countdown Start Sound is gone;
        // its saved value is still read.
        widgets.add(onOffButton("Kill Sound", cfg::isKillSound, cfg::setKillSound, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;

        if (cfg.isKillSound() || isSearchScan()) {
            widgets.add(SettingsButtonWidget.cycling(killSoundText(cfg), (btn, dir) -> {
                        cfg.setKillSoundId(nextSound(dir, cfg.getKillSoundId()));
                        cfg.save();
                        btn.setMessage(killSoundText(cfg));
                    }).bounds(contentX, y, contentWidth, 18).build());
            y += 22;
            widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, soundVolumeText(cfg), cfg.getSoundVolume()) {
                @Override
                protected void updateMessage() {
                    setMessage(soundVolumeText(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.setSoundVolume(Math.round(this.value * 20) / 20f);
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += 22;
        }

        dependents(widgets, requestRebuild, "Spawn Line", "Spawn Line Width");
        dependents(widgets, requestRebuild, "Kill Sound", "Kill Sound Type", "Sound Volume");
        return widgets;
    }

    private static String nextSound(int dir, String id) {
        return SettingsButtonWidget.step(com.killer560.hub.util.SoundChoice.byName(id), dir).name();
    }

    private static Component killSoundText(BloodCampConfig cfg) {
        return Component.literal("Kill Sound Type: "
                + com.killer560.hub.util.SoundChoice.byName(cfg.getKillSoundId()).label);
    }

    private static Component soundVolumeText(BloodCampConfig cfg) {
        return Component.literal(String.format(java.util.Locale.US, "Sound Volume: %.2f", cfg.getSoundVolume()));
    }

    private static Component timerScaleText(BloodCampConfig cfg) {
        return Component.literal(String.format(java.util.Locale.US, "Timer Text Scale: %.1fx", cfg.getTimerTextScale()));
    }

    private static Component spawnLineWidthText(BloodCampConfig cfg) {
        return Component.literal(String.format(java.util.Locale.US, "Spawn Line Width: %.1f", cfg.getSpawnLineWidth()));
    }
}
