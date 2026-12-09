package com.killer560.hub.gui.tab;

import com.killer560.hub.clicksound.ClickSounds;
import com.killer560.hub.clicksound.SoundEffect;
import com.killer560.hub.clicksound.SoundEffectConfig;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.util.ExternalOpen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Misc's Sound Effects: a master switch, a Set All control, then one group per game sound the mod can replace (hits, arrows,
 * pickups, doors, explosions, ...): its sound selector (Default, a preset or an imported file, the same list as the click)
 * with its Volume slider under it, a gap between groups. See {@link SoundEffect}.
 */
public class SoundEffectsTab extends BaseTab {

    /** The outcome of the last import, shown under the buttons until the tab is rebuilt by another action. */
    private static String status = "";
    /** What Set All applies; not saved. */
    private static String setAllChoice = ClickSounds.DEFAULT_ID;
    private static float setAllVolume = 1.0f;

    public SoundEffectsTab() {
        super("Sound Effects");
    }

    @Override
    public String cardDescription() {
        return "Swap hit and death sounds.";
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int gap = 8;
        int half = (contentWidth - gap) / 2;
        int rightW = Math.max(1, contentWidth - half - gap);
        var font = Minecraft.getInstance().font;
        SoundEffectConfig cfg = SoundEffectConfig.getInstance();
        int y = contentY;

        if (masterClosed(widgets, "Sound Effects", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 28;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Set All", false));
        y += 16;
        widgets.add(SettingsButtonWidget.cycling(setAllText(), (btn, dir) -> {
                    setAllChoice = ClickSounds.step(setAllChoice, dir);
                    btn.setMessage(setAllText());
                    ClickSounds.preview(setAllChoice, setAllVolume);
                }).bounds(contentX, y, half, 20).build());
        widgets.add(SettingsButtonWidget.builder(Component.literal("Apply To All"), btn -> {
                    for (SoundEffect effect : SoundEffect.values()) {
                        cfg.setChoice(effect, setAllChoice);
                    }
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX + half + gap, y, rightW, 20).build());
        y += 24;
        widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, setAllVolumeText(),
                setAllVolume / SoundEffectConfig.MAX_VOLUME) {
            @Override
            protected void updateMessage() {
                setMessage(setAllVolumeText());
            }

            @Override
            protected void applyValue() {
                setAllVolume = Math.round((float) (this.value * SoundEffectConfig.MAX_VOLUME) * 20) / 20f;
            }

            @Override
            public void onRelease(net.minecraft.client.input.MouseButtonEvent event) {
                super.onRelease(event);
                for (SoundEffect effect : SoundEffect.values()) {
                    cfg.setVolume(effect, setAllVolume);
                }
                cfg.save();
                requestRebuild.run();
            }
        });
        y += 30;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Sounds", false));
        y += 16;
        for (SoundEffect effect : SoundEffect.values()) {
            widgets.add(SettingsButtonWidget.cycling(choiceText(effect), (btn, dir) -> {
                        cfg.setChoice(effect, ClickSounds.step(cfg.getChoice(effect), dir));
                        cfg.save();
                        btn.setMessage(choiceText(effect));
                        ClickSounds.preview(cfg.getChoice(effect), cfg.getVolume(effect));
                    }).bounds(contentX, y, contentWidth, 20).build());
            y += 22;
            widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, volumeText(effect),
                    cfg.getVolume(effect) / SoundEffectConfig.MAX_VOLUME) {
                @Override
                protected void updateMessage() {
                    setMessage(volumeText(effect));
                }

                @Override
                protected void applyValue() {
                    float before = cfg.getVolume(effect);
                    cfg.setVolume(effect, (float) (this.value * SoundEffectConfig.MAX_VOLUME));
                    if (cfg.getVolume(effect) != before) {
                        saveOnRelease(cfg::save);   // a drag calls this every mouse move
                    }
                }

                @Override
                public void onRelease(net.minecraft.client.input.MouseButtonEvent event) {
                    super.onRelease(event);
                    ClickSounds.preview(cfg.getChoice(effect), cfg.getVolume(effect));
                }
            });
            y += 34;
        }

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Import", false));
        y += 16;
        widgets.add(SettingsButtonWidget.builder(Component.literal("Open Sound Folder"), btn ->
                ExternalOpen.path(ClickSounds.importDir())).bounds(contentX, y, half, 18).build());
        widgets.add(SettingsButtonWidget.builder(Component.literal("Import From Clipboard"), btn -> {
                    status = importFromClipboard();
                    requestRebuild.run();
                }).bounds(contentX + half + gap, y, rightW, 18).build());
        y += 22;
        if (!status.isEmpty()) {
            widgets.add(new StringWidget(contentX, y, contentWidth, 12, Component.literal(status), font));
        }
        return widgets;
    }

    /** Imports the clipboard's file into the sound folder (it is then in every row's list); the text to show. */
    static String importFromClipboard() {
        try {
            String name = ClickSounds.importClipboard(Minecraft.getInstance().keyboardHandler.getClipboard());
            return "§aImported " + name + ". Step a row's Sound to it.";
        } catch (IOException e) {
            return "§c" + e.getMessage();
        }
    }

    private static Component setAllText() {
        return Component.literal("Set All Sounds: §6" + ClickSounds.label(setAllChoice));
    }

    private static Component setAllVolumeText() {
        return Component.literal("Set All Volume: " + Math.round(setAllVolume * 100) + "%");
    }

    private static Component volumeText(SoundEffect effect) {
        return Component.literal(effect.label + " Volume: " + Math.round(SoundEffectConfig.getInstance().getVolume(effect) * 100) + "%");
    }

    private static Component choiceText(SoundEffect effect) {
        return Component.literal(effect.label + ": §6" + ClickSounds.label(SoundEffectConfig.getInstance().getChoice(effect)));
    }
}
