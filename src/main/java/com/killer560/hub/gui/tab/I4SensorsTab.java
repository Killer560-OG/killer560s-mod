package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.i4sensors.I4SensorsConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/** "Sharp Shooter (i4)" - everything i4 in one section, laid out like {@link SimonSaysTab}: the visual Solver on every build, then Auto i4
 *  plus the mirrored Auto Leap i4 trigger behind the red "Cheat Build - Automation" divider on the cheat build only.
 *  See {@link com.killer560.hub.i4sensors.AutoI4Feature}. */
public class I4SensorsTab extends BaseTab {

    public I4SensorsTab() {
        super("Sharp Shooter (i4)");
    }

    /** ON while any of its features is, OFF only when all are: the Solver, Auto i4 and I4 Leap are separate features. */
    @Override
    public List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Solver", "I4 Solved Popup", "Auto i4", "I4 Leap");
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
            y += 22;
        }
        y += 6;

        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return widgets;
        }

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Cheat Build - Automation", true));
        y += 16;

        widgets.add(onOffButton("Auto i4", cfg::isAutoI4Enabled, cfg::setAutoI4Enabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;

        if (cfg.isAutoI4Enabled() || isSearchScan()) {
            widgets.add(SettingsButtonWidget.cycling(rotateText(cfg), (btn, dir) -> {
                        cfg.setAutoI4Rotate(!cfg.isAutoI4Rotate());
                        cfg.save();
                        requestRebuild.run();
                    }).bounds(col2aX, y, col2W, 18).build());

            widgets.add(SettingsButtonWidget.cycling(weaponText(cfg), (btn, dir) -> {
                        cfg.setAutoI4Weapon(SettingsButtonWidget.step(cfg.getAutoI4Weapon(), dir));
                        cfg.save();
                        requestRebuild.run();
                    }).bounds(col2bX, y, col2W, 18).build());
            y += 22;

            boolean terminator = cfg.getAutoI4Weapon() == I4SensorsConfig.Weapon.TERMINATOR;
            if (cfg.isAutoI4Rotate()) {
                double norm = cfg.getAutoI4RotationTimeMs() / (double) I4SensorsConfig.MAX_ROTATION_TIME_MS;
                widgets.add(new ThemedSliderButton(contentX, y, terminator ? col2W : contentWidth, 18,
                        Component.literal(rotationLabel(cfg)), norm) {
                    @Override
                    protected void updateMessage() {
                        setMessage(Component.literal(rotationLabel(cfg)));
                    }

                    @Override
                    protected void applyValue() {
                        cfg.setAutoI4RotationTimeMs((int) Math.round(this.value * I4SensorsConfig.MAX_ROTATION_TIME_MS));
                        saveOnRelease(() -> cfg.save());
                    }
                });
            }
            if (terminator) {
                int predX = cfg.isAutoI4Rotate() ? col2bX : contentX;
                int predW = cfg.isAutoI4Rotate() ? col2W : contentWidth;
                widgets.add(onOffButton("Predictions", cfg::getAutoI4PredictionsSetting, cfg::setAutoI4Predictions,
                        cfg::save, null, predX, y, predW, 18));
            }
            if (cfg.isAutoI4Rotate() || terminator) {
                y += 22;
            }
            if (terminator) {
                double leadNorm = cfg.getAutoI4PrefireLeadMs() / (double) I4SensorsConfig.MAX_PREFIRE_LEAD_MS;
                widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18,
                        Component.literal(prefireLeadLabel(cfg)), leadNorm) {
                    @Override
                    protected void updateMessage() {
                        setMessage(Component.literal(prefireLeadLabel(cfg)));
                    }

                    @Override
                    protected void applyValue() {
                        // 100 ms steps
                        int ms = (int) Math.round(this.value * I4SensorsConfig.MAX_PREFIRE_LEAD_MS / 100.0) * 100;
                        cfg.setAutoI4PrefireLeadMs(ms);
                        saveOnRelease(() -> cfg.save());
                    }
                });
                y += 22;
            }

            widgets.add(onOffButton("Auto Swap To Bow", cfg::isAutoSwapToBow, cfg::setAutoSwapToBow, cfg::save,
                    null, contentX, y, contentWidth, 18));
            y += 22;
            widgets.add(onOffButton("Terror Aim", cfg::isAutoI4TerrorAim, cfg::setAutoI4TerrorAim, cfg::save,
                    null, contentX, y, contentWidth, 18));
            y += 22;

            widgets.add(msRange(contentX, y, contentWidth, "Delay", I4SensorsConfig.MIN_DELAY, I4SensorsConfig.MAX_DELAY,
                    cfg.getDelayMin(), cfg.getDelayMax(), cfg::setDelayRange, cfg::save));
            y += 22;

            widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18,
                    Component.literal(accuracyLabel(cfg)), cfg.getShotAccuracyPercent() / 100.0) {
                @Override
                protected void updateMessage() {
                    setMessage(Component.literal(accuracyLabel(cfg)));
                }

                @Override
                protected void applyValue() {
                    cfg.setShotAccuracyPercent((int) Math.round(this.value * 100));
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += 22;

            widgets.add(onOffButton("Auto Mask", cfg::isAutoMask, cfg::setAutoMask, cfg::save, requestRebuild,
                    cfg.isAutoMask() ? col2aX : contentX, y, cfg.isAutoMask() ? col2W : contentWidth, 18));
            if (cfg.isAutoMask()) {
                widgets.add(SettingsButtonWidget.cycling(orderText(cfg), (btn, dir) -> {
                            cfg.setMaskOrderIndex(cfg.getMaskOrderIndex() + dir);
                            cfg.save();
                            btn.setMessage(orderText(cfg));
                        }).bounds(col2bX, y, col2W, 18).build());
            }
            y += 22;
        }

        // i4 Leap Out: its own section, independent of the general auto leaps.
        y += 6;
        y = com.killer560.hub.fastleap.I4LeapSection.build(widgets, contentX, y, contentWidth, requestRebuild);

        return widgets;
    }

    private static String accuracyLabel(I4SensorsConfig cfg) {
        return "Shot Accuracy: " + cfg.getShotAccuracyPercent() + "%";
    }

    private static String prefireLeadLabel(I4SensorsConfig cfg) {
        return "Prefire Lead: " + cfg.getAutoI4PrefireLeadMs() + " ms";
    }

    private static String rotationLabel(I4SensorsConfig cfg) {
        return "Rotation Time: " + cfg.getAutoI4RotationTimeMs() + " ms";
    }

    private static Component rotateText(I4SensorsConfig cfg) {
        return Component.literal(cfg.isAutoI4Rotate() ? "Mode: §bRotate" : "Mode: §bNo Rotate");
    }

    private static Component weaponText(I4SensorsConfig cfg) {
        return Component.literal("Weapon: §b" + cfg.getAutoI4Weapon().label);
    }

    private static Component orderText(I4SensorsConfig cfg) {
        return Component.literal("Order: §b" + I4SensorsConfig.orderLabel(cfg.getMaskOrder()));
    }
}
