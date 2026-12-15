package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.i4sensors.I4SensorsConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/** "Sharp Shooter (i4)" - the visual i4 Solver, on every build. Auto i4 and I4 Leap moved to {@link AutoI4Tab}
 *  (cheat only) on 2026-12-02 (killer560: "split the I4 solver and the auto I4 cheat related things into two
 *  different tabs"); same config, same keys. */
public class I4SensorsTab extends BaseTab {

    public I4SensorsTab() {
        super("Sharp Shooter (i4)");
    }

    /** ON while the Solver or the popup is, OFF only when both are (separate features). */
    @Override
    public List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Solver", "I4 Solved Popup");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        I4SensorsConfig cfg = I4SensorsConfig.getInstance();
        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2aX = contentX;
        int col2bX = contentX + col2W + gap;

        widgets.add(onOffButton("Solver", cfg::isSolverEnabled, cfg::setSolverEnabled, cfg::save,
                null, col2aX, y, col2W, 18));

        widgets.add(SettingsButtonWidget.builder(com.killer560.hub.gui.ColorSwatch.label("Hit Color", cfg.getSolverHitColor()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new com.killer560.hub.gui.ColorPickerScreen(McCompat.screen(client), "Hit Color",
                            cfg.getSolverHitColor(), I4SensorsConfig.DEFAULT_HIT_COLOR, argb -> {
                        cfg.setSolverHitColor(argb);
                        cfg.save();
                    }));
                }).bounds(col2bX, y, col2W, 18).build());
        y += 22;
        y = BoxStyleRows.add(widgets, com.killer560.hub.util.BoxStyles.I4_SOLVER, contentX, y, contentWidth);

        widgets.add(onOffButton("Show Predictions", cfg::isSolverShowPredictions, cfg::setSolverShowPredictions, cfg::save,
                null, col2aX, y, col2W, 18));

        widgets.add(SettingsButtonWidget.builder(com.killer560.hub.gui.ColorSwatch.label("Prediction Color", cfg.getSolverColor()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new com.killer560.hub.gui.ColorPickerScreen(McCompat.screen(client), "Prediction Color",
                            cfg.getSolverColor(), I4SensorsConfig.DEFAULT_SOLVER_COLOR, argb -> {
                        cfg.setSolverColor(argb);
                        cfg.save();
                    }));
                }).bounds(col2bX, y, col2W, 18).build());
        y += 22;

        widgets.add(onOffButton("I4 Solved Popup", cfg::isSolvedPopup, cfg::setSolvedPopup, cfg::save,
                requestRebuild, col2aX, y, col2W, 18));
        y += 22;
        if (cfg.isSolvedPopup() || isSearchScan()) {
            widgets.add(onOffButton("Bers Only", cfg::isSolvedPopupBersOnly, cfg::setSolvedPopupBersOnly, cfg::save,
                    null, col2aX, y, col2W, 18));
        }
        dependents(widgets, requestRebuild, "Solver", cfg.isSolverEnabled(), "Hit Color", "Show Predictions");
        dependents(widgets, requestRebuild, "Solver|Show Predictions", cfg.isSolverEnabled() && cfg.isSolverShowPredictions(), "Prediction Color");
        dependents(widgets, requestRebuild, "Solver", "Box Style", "Fill Opacity");
        return widgets;
    }
}
