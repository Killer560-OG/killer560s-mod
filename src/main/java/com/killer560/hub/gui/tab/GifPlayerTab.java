package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.util.ExternalOpen;
import com.killer560.hub.gifplayer.GifAudioFeature;
import com.killer560.hub.gifplayer.GifPlayerConfig;
import com.killer560.hub.gifplayer.GifPlayerFeature;
import com.killer560.hub.notify.ModOverlayMessage;
import net.minecraft.client.Minecraft;
import com.killer560.hub.gui.ThemedSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** GIF Player settings: separate master toggles for GIFs and audio, speed/volume sliders (also typeable), a shortcut to the drop
 *  folder and a toggle per gif/audio file. Position and size are set in the HUD editor, not here. */
public class GifPlayerTab extends BaseTab {

    private static final float MIN_SPEED = 0.25f;
    private static final float MAX_SPEED = 4.0f;
    private static final int FILE_ROW_H = 18;

    public GifPlayerTab() {
        super("GIF Player");
    }

    /** GIF audio plays on its own flag (GifAudioFeature), so the card is ON while any of the independent features is on. */
    @Override
    public java.util.List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(
            java.util.List<net.minecraft.client.gui.components.AbstractWidget> built) {
        return switchRows(built, "GIFs", "Audio");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;

        widgets.add(SettingsButtonWidget.builder(gifEnabledText(), btn -> {
                    GifPlayerConfig cfg = GifPlayerConfig.getInstance();
                    cfg.setEnabled(!cfg.isEnabled());
                    cfg.save();
                    btn.setMessage(gifEnabledText());
                    requestRebuild.run();
                }).bounds(contentX, y, 220, 20).build());
        widgets.add(SettingsButtonWidget.builder(audioEnabledText(), btn -> {
                    GifPlayerConfig cfg = GifPlayerConfig.getInstance();
                    cfg.setAudioEnabled(!cfg.isAudioEnabled());
                    cfg.save();
                    GifAudioFeature.setEnabled(cfg.isAudioEnabled());
                    btn.setMessage(audioEnabledText());
                    requestRebuild.run();
                }).bounds(contentX + 226, y, contentWidth - 226, 20).build());
        y += 26;

        if (GifPlayerConfig.getInstance().isEnabled() || isSearchScan()) {
            double speedNormalized = (GifPlayerConfig.getInstance().getSpeedMultiplier() - MIN_SPEED) / (MAX_SPEED - MIN_SPEED);
            widgets.add(new ThemedSliderButton(contentX, y, 160 - exactW(), 20, speedText(), speedNormalized) {
                @Override
                protected void updateMessage() {
                    setMessage(speedText());
                }

                @Override
                protected void applyValue() {
                    GifPlayerConfig cfg = GifPlayerConfig.getInstance();
                    cfg.setSpeedMultiplier(MIN_SPEED + (float) this.value * (MAX_SPEED - MIN_SPEED));
                    saveOnRelease(() -> cfg.save());
                }
            });
            exactLabel(widgets, contentX + 166, y, 20);
            CommitEditBox speedField = new CommitEditBox(Minecraft.getInstance().font, contentX + 166, y, contentWidth - 166, 20,
                    Component.literal("Speed"));
            speedField.setMaxLength(8);
            speedField.setValue(String.format(java.util.Locale.US, "%.2f", GifPlayerConfig.getInstance().getSpeedMultiplier()));
            widgets.add(speedField);
            speedField.appliesOnFinish(() -> {
                Float parsed = parseFloat(speedField.getValue());
                if (parsed == null) {
                    ModOverlayMessage.show("§c[Killer560's Mod] Invalid speed - enter a number like 1.5", 3000);
                    speedField.rejected();
                    return;
                }
                GifPlayerConfig cfg = GifPlayerConfig.getInstance();
                cfg.setSpeedMultiplier(Math.max(MIN_SPEED, Math.min(MAX_SPEED, parsed)));
                cfg.save();
                CommitEditBox.rebuildWhenIdle(requestRebuild);
            });
            y += 26;
        }

        if (GifPlayerConfig.getInstance().isAudioEnabled() || isSearchScan()) {
            widgets.add(new ThemedSliderButton(contentX, y, 160 - exactW(), 20, volumeText(), GifPlayerConfig.getInstance().getVolume()) {
                @Override
                protected void updateMessage() {
                    setMessage(volumeText());
                }

                @Override
                protected void applyValue() {
                    GifPlayerConfig cfg = GifPlayerConfig.getInstance();
                    cfg.setVolume((float) this.value);
                    saveOnRelease(() -> cfg.save());
                    GifAudioFeature.applyVolume();
                }
            });
            exactLabel(widgets, contentX + 166, y, 20);
            CommitEditBox volumeField = new CommitEditBox(Minecraft.getInstance().font, contentX + 166, y, contentWidth - 166, 20,
                    Component.literal("Volume"));
            volumeField.setMaxLength(8);
            volumeField.setValue(String.format("%.0f", GifPlayerConfig.getInstance().getVolume() * 100));
            widgets.add(volumeField);
            volumeField.appliesOnFinish(() -> {
                Float parsed = parseFloat(volumeField.getValue());
                if (parsed == null) {
                    ModOverlayMessage.show("§c[Killer560's Mod] Invalid volume - enter a number like 50", 3000);
                    volumeField.rejected();
                    return;
                }
                GifPlayerConfig cfg = GifPlayerConfig.getInstance();
                cfg.setVolume(Math.max(0f, Math.min(100f, parsed)) / 100f);
                cfg.save();
                GifAudioFeature.applyVolume();
                CommitEditBox.rebuildWhenIdle(requestRebuild);
            });
            y += 30;
        }

        widgets.add(SettingsButtonWidget.builder(Component.literal("Open GIF / Audio Folder"), btn -> openFolder())
                .bounds(contentX, y, 220, 20).build());
        y += 24;

        widgets.add(SettingsButtonWidget.builder(Component.literal("Rescan Folder"), btn -> {
                    GifPlayerFeature.reload();
                    requestRebuild.run();
                }).bounds(contentX, y, 220, 20).build());
        y += 28;

        widgets.add(new StringWidget(contentX, y, contentWidth, 12,
                Component.literal("GIFs and pictures (toggle which ones show at once):"), Minecraft.getInstance().font));
        y += 14;
        List<String> gifFiles = GifPlayerFeature.listedFileNames();
        if (gifFiles.isEmpty()) {
            widgets.add(new StringWidget(contentX, y, contentWidth, 12,
                    Component.literal("§7No GIF or picture files found."), Minecraft.getInstance().font));
            y += FILE_ROW_H;
        }
        for (String name : gifFiles) {
            boolean on = GifPlayerConfig.getInstance().isGifFileEnabled(name);
            widgets.add(fileTip(SettingsButtonWidget.builder(fileToggleText(GifPlayerFeature.displayName(name), on), btn -> {
                        GifPlayerConfig cfg = GifPlayerConfig.getInstance();
                        cfg.setGifFileEnabled(name, !cfg.isGifFileEnabled(name));
                        cfg.save();
                        GifPlayerFeature.reload();
                        requestRebuild.run();
                    }).bounds(contentX, y, contentWidth, FILE_ROW_H).build(),
                    "Shows or hides this GIF or picture on screen. Every one that is on is drawn at once, each with its own position and size in the HUD editor."));
            y += FILE_ROW_H + 2;
        }
        y += 8;

        widgets.add(new StringWidget(contentX, y, contentWidth, 12,
                Component.literal("Audio (WAV/AIFF/AU native, .mp3 auto-converted):"), Minecraft.getInstance().font));
        y += 14;
        List<String> audioFiles = GifAudioFeature.discoverFileNames();
        if (audioFiles.isEmpty()) {
            widgets.add(new StringWidget(contentX, y, contentWidth, 12,
                    Component.literal("§7No audio files found."), Minecraft.getInstance().font));
            y += FILE_ROW_H;
        }
        for (String name : audioFiles) {
            boolean on = GifPlayerConfig.getInstance().isAudioFileEnabled(name);
            widgets.add(fileTip(SettingsButtonWidget.builder(fileToggleText(name, on), btn -> {
                        GifPlayerConfig cfg = GifPlayerConfig.getInstance();
                        cfg.setAudioFileEnabled(name, !cfg.isAudioFileEnabled(name));
                        cfg.save();
                        GifPlayerFeature.reload();
                        requestRebuild.run();
                    }).bounds(contentX, y, contentWidth, FILE_ROW_H).build(),
                    "Turns this audio file on or off. Every file that is on loops at once at the Volume above."));
            y += FILE_ROW_H + 2;
        }
        return widgets;
    }

    /** A file row's name is the file's, so its hover text is set on the widget rather than looked up by label. */
    private static SettingsButtonWidget fileTip(SettingsButtonWidget w, String tip) {
        com.killer560.hub.gui.SettingTooltips.live(w, () -> tip);
        return w;
    }

    private static Float parseFloat(String text) {
        try {
            return Float.parseFloat(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void openFolder() {
        try {
            ExternalOpen.path(GifPlayerFeature.folder()); // AWT is headless in MC
        } catch (Exception e) {
            ModOverlayMessage.show("§c[Killer560's Mod] Couldn't open GIF / audio folder: " + e.getMessage(), 4000);
        }
    }

    private static Component gifEnabledText() {
        return Component.literal("GIFs: "
                + (GifPlayerConfig.getInstance().isEnabled() ? "§aON" : "§cOFF"));
    }

    private static Component audioEnabledText() {
        return Component.literal("Audio: "
                + (GifPlayerConfig.getInstance().isAudioEnabled() ? "§aON" : "§cOFF"));
    }

    private static Component speedText() {
        return Component.literal(String.format("Speed: §b%.2fx", GifPlayerConfig.getInstance().getSpeedMultiplier()));
    }

    private static Component volumeText() {
        return Component.literal(String.format("Volume: §b%.0f%%", GifPlayerConfig.getInstance().getVolume() * 100));
    }

    private static Component fileToggleText(String filename, boolean on) {
        return Component.literal((on ? "§a[ON] " : "§c[OFF] ") + "§f" + filename);
    }
}
