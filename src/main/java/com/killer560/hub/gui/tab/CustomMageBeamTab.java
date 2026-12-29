package com.killer560.hub.gui.tab;

import com.killer560.hub.dungeonextras.DungeonExtrasConfig;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import com.killer560.hub.compat.McCompat;

/** Custom Mage Beam - see {@link com.killer560.hub.dungeonextras.MageBeamFeature}. Both builds. Shares
 *  {@link DungeonExtrasConfig} with {@link AutoDialogueTab} and {@link BreakerAuraTab}. */
public class CustomMageBeamTab extends BaseTab {

    public CustomMageBeamTab() {
        super("Custom Mage Beam");
    }

    /** Hide Beam runs on its own flag, so the card reads ON while either is on. */
    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Custom Mage Beam", "Hide Beam");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        DungeonExtrasConfig cfg = DungeonExtrasConfig.getInstance();
        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2bX = contentX + col2W + gap;
        int y = contentY;

        boolean closed = masterClosed(widgets, "Custom Mage Beam", cfg::isMageBeamEnabled, cfg::setMageBeamEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth);
        y += 26;
        widgets.add(onOffButton("Hide Beam", cfg::isMageBeamHiddenRaw, cfg::setMageBeamHidden, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 20;
        if (closed) {
            return widgets;
        }

        widgets.add(onOffButton("Fade", cfg::isMageBeamFade, cfg::setMageBeamFade, cfg::save,
                null, col2bX, y, col2W, 18));
        y += 20;

        widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Beam Color", cfg.getMageBeamColor()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Beam Color",
                            cfg.getMageBeamColor(), DungeonExtrasConfig.DEFAULT_BEAM_COLOR, argb -> {
                        cfg.setMageBeamColor(argb);
                        cfg.save();
                    }));
                }).bounds(contentX, y, col2W, 18).build());
        float widthSpan = DungeonExtrasConfig.MAX_BEAM_WIDTH - DungeonExtrasConfig.MIN_BEAM_WIDTH;
        widgets.add(new ThemedSliderButton(col2bX, y, col2W, 18, widthText(cfg),
                (cfg.getMageBeamWidth() - DungeonExtrasConfig.MIN_BEAM_WIDTH) / widthSpan) {
            @Override
            protected void updateMessage() {
                setMessage(widthText(cfg));
            }

            @Override
            protected void applyValue() {
                float raw = DungeonExtrasConfig.MIN_BEAM_WIDTH + (float) this.value * widthSpan;
                cfg.setMageBeamWidth(Math.round(raw * 2f) / 2f);
                saveOnRelease(() -> cfg.save());
            }
        });
        y += 20;

        widgets.add(SettingsButtonWidget.cycling(shapeText(cfg), (btn, dir) -> {
                    cfg.setMageBeamShape(SettingsButtonWidget.step(cfg.getMageBeamShape(), dir,
                            DungeonExtrasConfig.BEAM_SHAPE_NAMES.length));
                    cfg.save();
                    btn.setMessage(shapeText(cfg));
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 20;

        // Color Mode: Solid, Fade (start to end) or Rotating (a rainbow along the beam).
        widgets.add(SettingsButtonWidget.cycling(colorModeText(cfg), (btn, dir) -> {
                    cfg.setMageBeamColorMode(SettingsButtonWidget.step(cfg.getMageBeamColorMode(), dir,
                            DungeonExtrasConfig.BEAM_COLOR_MODE_NAMES.length));
                    cfg.save();
                    btn.setMessage(colorModeText(cfg));
                    if (requestRebuild != null) {
                        requestRebuild.run();
                    }
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 20;
        if (cfg.getMageBeamColorMode() == DungeonExtrasConfig.BEAM_COLOR_FADE || isSearchScan()) {
            widgets.add(SettingsButtonWidget.builder(ColorSwatch.label("Fade Color", cfg.getMageBeamColor2()), btn -> {
                        Minecraft client = Minecraft.getInstance();
                        McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Fade Color",
                                cfg.getMageBeamColor2(), DungeonExtrasConfig.DEFAULT_BEAM_COLOR_2, argb -> {
                            cfg.setMageBeamColor2(argb);
                            cfg.save();
                        }));
                    }).bounds(contentX, y, contentWidth, 18).build());
            y += 20;
        }

        widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, durationText(cfg),
                (cfg.getMageBeamDurationTicks() - 5) / 95.0) {
            @Override
            protected void updateMessage() {
                setMessage(durationText(cfg));
            }

            @Override
            protected void applyValue() {
                cfg.setMageBeamDurationTicks((int) Math.round(5 + this.value * 95));
                saveOnRelease(() -> cfg.save());
            }
        });
        y += 26;

        return widgets;
    }

    private static Component widthText(DungeonExtrasConfig cfg) {
        return Component.literal(String.format(Locale.US, "Width: %.1f", cfg.getMageBeamWidth()));
    }

    private static Component shapeText(DungeonExtrasConfig cfg) {
        return Component.literal("Shape: " + DungeonExtrasConfig.BEAM_SHAPE_NAMES[cfg.getMageBeamShape()]);
    }

    private static Component colorModeText(DungeonExtrasConfig cfg) {
        return Component.literal("Color Mode: " + DungeonExtrasConfig.BEAM_COLOR_MODE_NAMES[cfg.getMageBeamColorMode()]);
    }

    private static Component durationText(DungeonExtrasConfig cfg) {
        return Component.literal("Duration: " + cfg.getMageBeamDurationTicks() + " ticks");
    }
}
