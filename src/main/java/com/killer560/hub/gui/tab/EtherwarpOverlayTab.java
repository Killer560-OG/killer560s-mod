package com.killer560.hub.gui.tab;

import com.killer560.hub.etherwarpoverlay.EtherwarpOverlayConfig;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import com.killer560.hub.compat.McCompat;

/** Etherwarp Overlay settings - see {@link com.killer560.hub.etherwarpoverlay.EtherwarpOverlayFeature}'s class doc. */
public class EtherwarpOverlayTab extends BaseTab {

    public EtherwarpOverlayTab() {
        super("Etherwarp Overlay");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        EtherwarpOverlayConfig cfg = EtherwarpOverlayConfig.getInstance();
        int gap = 8;
        int colW = (contentWidth - gap) / 2;
        int col2X = contentX + colW + gap;

        if (masterClosed(widgets, "Etherwarp Overlay", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        widgets.add(SettingsButtonWidget.builder(onOff("Show When Failed", cfg.isShowWhenFailed()), btn -> {
                    cfg.setShowWhenFailed(!cfg.isShowWhenFailed());
                    cfg.save();
                    // The Failed Color button only shows while failed spots are drawn at all.
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;

        widgets.add(onOffButton("Precise Outline", cfg::isPreciseOutline, cfg::setPreciseOutline, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;

        float span = EtherwarpOverlayConfig.MAX_LINE_WIDTH - EtherwarpOverlayConfig.MIN_LINE_WIDTH;
        widgets.add(normSlider(contentX, y, contentWidth, 18,
                () -> String.format(java.util.Locale.US, "Line Width: %.1f", cfg.getLineWidth()),
                (cfg.getLineWidth() - EtherwarpOverlayConfig.MIN_LINE_WIDTH) / span,
                v -> cfg.setLineWidth(Math.round((EtherwarpOverlayConfig.MIN_LINE_WIDTH + (float) v * span) * 2f) / 2f), cfg::save));
        y += 22;

        widgets.add(onOffButton("Show Through Blocks", cfg::isShowThroughBlocks, cfg::setShowThroughBlocks, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;

        widgets.add(onOffButton("Crosshair On Server Aim", cfg::isServerCrosshair, cfg::setServerCrosshair, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;

        widgets.add(onOffButton("Steady Landing Check", cfg::isSteadyCheck, cfg::setSteadyCheck, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;

        widgets.add(onOffButton("Explain Missed Landing", cfg::isExplainMiss, cfg::setExplainMiss, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;

        // Style + colors (a color option and a filled option).
        widgets.add(SettingsButtonWidget.cycling(styleText(cfg), (btn, dir) -> {
                    cfg.setStyle(dir > 0 ? cfg.getStyle().next() : cfg.getStyle().previous());
                    cfg.save();
                    btn.setMessage(styleText(cfg));
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;

        widgets.add(colorButton(contentX, y, colW, "Safe Color", cfg.getSafeColor(),
                EtherwarpOverlayConfig.DEFAULT_SAFE_COLOR, cfg::setSafeColor));
        if (cfg.isShowWhenFailed() || isSearchScan()) {
            widgets.add(colorButton(col2X, y, colW, "Failed Color", cfg.getFailedColor(),
                    EtherwarpOverlayConfig.DEFAULT_FAILED_COLOR, cfg::setFailedColor));
        }
        y += 26;

        dependents(widgets, requestRebuild, "Show When Failed", "Failed Color");
        return widgets;
    }

    private static AbstractWidget colorButton(int x, int y, int width, String name, int current, int defaultColor,
                                              IntConsumer setter) {
        return SettingsButtonWidget.builder(ColorSwatch.label(name, current), btn -> {
            Minecraft client = Minecraft.getInstance();
            McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), name, current, defaultColor, argb -> {
                setter.accept(argb);
                EtherwarpOverlayConfig.getInstance().save();
            }));
        }).bounds(x, y, width, 18).build();
    }

    private static Component styleText(EtherwarpOverlayConfig cfg) {
        return Component.literal("Style: §b" + cfg.getStyle().label);
    }
}
