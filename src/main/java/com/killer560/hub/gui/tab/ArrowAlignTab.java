package com.killer560.hub.gui.tab;

import com.killer560.hub.arrowalign.ArrowAlignConfig;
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

/** Arrow Align (F7/M7 P3 third device) solver settings - see {@link com.killer560.hub.arrowalign.ArrowAlignFeature}.
 *  Trigger Bot and Aura moved to {@link AutoArrowAlignTab} (cheat only) on 2026-12-02 (killer560: "split that just
 *  like I4 into a legit and a cheat setting"); same config, same keys. */
public class ArrowAlignTab extends BaseTab {

    public ArrowAlignTab() {
        super("Arrow Align");
    }

    /** Solver, Prevent Misclicks and Solve Time each check only their own flag. Several independent features side by side, so the card is ON while any is on
     *  (CLAUDE.md masterToggles rule; menufix-1102 sweep). */
    @Override
    public java.util.List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(
            java.util.List<net.minecraft.client.gui.components.AbstractWidget> built) {
        return switchRows(built, "Solver", "Prevent Misclicks", "Solve Time");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        ArrowAlignConfig cfg = ArrowAlignConfig.getInstance();

        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2aX = contentX;
        int col2bX = contentX + col2W + gap;

        widgets.add(onOffButton("Solver", cfg::getSolverRaw, cfg::setSolverEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 24;

        if (cfg.getSolverRaw() || isSearchScan()) {
            widgets.add(onOffButton("Highlight Frames", cfg::isHighlightFrames, cfg::setHighlightFrames, cfg::save,
                    requestRebuild, col2aX, y, col2W, 18));

            float minScale = ArrowAlignConfig.MIN_NUMBER_SCALE;
            float maxScale = ArrowAlignConfig.MAX_NUMBER_SCALE;
            double scaleNorm = (cfg.getNumberScale() - minScale) / (double) (maxScale - minScale);
            widgets.add(new ThemedSliderButton(col2bX, y, col2W, 18, scaleText(cfg), scaleNorm) {
                @Override
                protected void updateMessage() {
                    setMessage(scaleText(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.setNumberScale((float) (minScale + this.value * (maxScale - minScale)));
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += 22;

            if (cfg.isHighlightFrames() || isSearchScan()) {
                widgets.add(SettingsButtonWidget.builder(
                        ColorSwatch.label("Highlight Color", cfg.getHighlightColor()), btn -> {
                            Minecraft client = Minecraft.getInstance();
                            McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Highlight Color",
                                    cfg.getHighlightColor(), ArrowAlignConfig.DEFAULT_HIGHLIGHT_COLOR, argb -> {
                                cfg.setHighlightColor(argb);
                                cfg.save();
                            }));
                        }).bounds(contentX, y, contentWidth, 18).build());
                y += 22;
                y = BoxStyleRows.add(widgets, com.killer560.hub.util.BoxStyles.ARROW_ALIGN, contentX, y, contentWidth);
            }
        }
        y += 6;

        widgets.add(onOffButton("Prevent Misclicks", cfg::getPreventMisclicksRaw, cfg::setPreventMisclicksEnabled,
                cfg::save, requestRebuild, cfg.getPreventMisclicksRaw() ? col2aX : contentX, y,
                cfg.getPreventMisclicksRaw() ? col2W : contentWidth, 18));

        if (cfg.getPreventMisclicksRaw() || isSearchScan()) {
            widgets.add(onOffButton("Crouch To Override", cfg::isCrouchOverride, cfg::setCrouchOverride, cfg::save,
                    null, col2bX, y, col2W, 18));
        }
        y += 22;

        widgets.add(onOffButton("Solve Time", cfg::getSolveTimeRaw, cfg::setSolveTimeEnabled, cfg::save,
                null, contentX, y, contentWidth, 18));

        return widgets;
    }

    private static Component scaleText(ArrowAlignConfig cfg) {
        return Component.literal(String.format(Locale.US, "Scale: %.2fx", cfg.getNumberScale()));
    }
}
