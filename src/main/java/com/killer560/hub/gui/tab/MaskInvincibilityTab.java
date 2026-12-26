package com.killer560.hub.gui.tab;

import com.killer560.hub.util.SoundChoice;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.maskinvincibility.MaskInvincibilityConfig;
import com.killer560.hub.maskinvincibility.MaskProcSound;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Mask/pet invincibility timer settings, see {@link com.killer560.hub.maskinvincibility.MaskInvincibilityFeature}.
 *  The cheat-build auto-swap has its own tab, {@link AutoMaskTab}. */
public class MaskInvincibilityTab extends BaseTab {

    public MaskInvincibilityTab() {
        super("Mask Invincibility");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        MaskInvincibilityConfig cfg = MaskInvincibilityConfig.getInstance();
        int col1 = contentX;
        int col2 = contentX + 108;
        int col3 = contentX + 216;

        if (masterClosed(widgets, "Mask Invincibility", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, 220)) {
            return widgets;
        }
        y += 26;

        widgets.add(onOffButton("Spirit", cfg::isShowSpirit, cfg::setShowSpirit, cfg::save, null, col1, y, 100, 18));

        widgets.add(onOffButton("Bonzo", cfg::isShowBonzo, cfg::setShowBonzo, cfg::save, null, col2, y, 100, 18));

        widgets.add(onOffButton("Phoenix", cfg::isShowPhoenix, cfg::setShowPhoenix, cfg::save, null, col3, y, 108, 18));
        y += 22;

        widgets.add(onOffButton("Item Icons", cfg::isShowItemIcons, cfg::setShowItemIcons, cfg::save,
                requestRebuild, col1, y, 100, 18));

        if (cfg.isShowItemIcons() || isSearchScan()) {
            widgets.add(onOffButton("Hide Mask Names", cfg::isHideMaskNames, cfg::setHideMaskNames, cfg::save,
                    null, col2, y, 208, 18));
        }
        y += 22;

        // Announce To Party is the only announce, full width.
        widgets.add(onOffButton("Announce To Party", cfg::isAnnounceToParty, cfg::setAnnounceToParty, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Proc Title", cfg::isProcTitle, cfg::setProcTitle, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Proc Sound", cfg::isProcSound, cfg::setProcSound, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;
        if (cfg.isProcSound() || isSearchScan()) {
            int gap = 8;
            int half = (contentWidth - gap) / 2;
            int colB = contentX + half + gap;
            widgets.add(SettingsButtonWidget.cycling(soundLabel(cfg), (btn, dir) -> {
                        cfg.setProcSoundId(SettingsButtonWidget.step(SoundChoice.byName(cfg.getProcSoundId()), dir).name());
                        cfg.save();
                        btn.setMessage(soundLabel(cfg));
                    }).bounds(contentX, y, half, 18).build());
            widgets.add(SettingsButtonWidget.builder(Component.literal("Test"), btn -> MaskProcSound.play(cfg))
                    .bounds(colB, y, half, 18).build());
            y += 22;
            widgets.add(new ThemedSliderButton(contentX, y, half, 18, volumeLabel(cfg), cfg.getProcSoundVolume()) {
                @Override
                protected void updateMessage() {
                    setMessage(volumeLabel(cfg));
                }

                @Override
                protected void applyValue() {
                    float v = Math.round(this.value * 10) / 10f;
                    if (v != cfg.getProcSoundVolume()) {
                        cfg.setProcSoundVolume(v);
                        saveOnRelease(cfg::save);
                    }
                }
            });
            widgets.add(new ThemedSliderButton(colB, y, half, 18, pitchLabel(cfg), cfg.getProcSoundPitch() / 2.0) {
                @Override
                protected void updateMessage() {
                    setMessage(pitchLabel(cfg));
                }

                @Override
                protected void applyValue() {
                    float p = Math.round(this.value * 20) / 10f;
                    if (p != cfg.getProcSoundPitch()) {
                        cfg.setProcSoundPitch(p);
                        saveOnRelease(cfg::save);
                    }
                }
            });
            y += 22;
        }

        // Even halves of the tab's content width.
        int gateGap = 8;
        int gateW = (contentWidth - gateGap) / 2;
        widgets.add(onOffButton("Only In Dungeons", cfg::isOnlyInDungeons, cfg::setOnlyInDungeons, cfg::save,
                null, contentX, y, gateW, 18));

        widgets.add(onOffButton("Boss Only", cfg::isBossOnly, cfg::setBossOnly, cfg::save,
                null, contentX + gateW + gateGap, y, gateW, 18));
        y += 22;

        hudTextRows(widgets, "mask_invincibility", "", false, contentX, contentWidth);
        dependents(widgets, requestRebuild, "Proc Sound", "Sound", "Test", "Volume", "Pitch");
        return widgets;
    }

    private static Component soundLabel(MaskInvincibilityConfig cfg) {
        return Component.literal("Sound: " + SoundChoice.byName(cfg.getProcSoundId()).label);
    }

    private static Component volumeLabel(MaskInvincibilityConfig cfg) {
        return Component.literal(String.format(Locale.US, "Volume: %.1f", cfg.getProcSoundVolume()));
    }

    private static Component pitchLabel(MaskInvincibilityConfig cfg) {
        return Component.literal(String.format(Locale.US, "Pitch: %.1f", cfg.getProcSoundPitch()));
    }
}
