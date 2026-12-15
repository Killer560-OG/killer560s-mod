package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.i4sensors.I4SensorsConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Auto i4 - the cheat half of Sharp Shooter (i4), split out of {@link I4SensorsTab} on 2026-12-02 (killer560:
 *  "split the I4 solver and the auto I4 cheat related things into two different tabs"): Auto i4 (Mode, Weapon,
 *  Rotation Time, Predictions, Prefire Lead, Auto Swap To Bow, Terror Aim, Delay, Shot Accuracy, Aim Shake, Auto Mask + Order, Auto Stun Goldor + Stun Release Offset)
 *  and I4 Leap. Cheat build only; same config files and keys as before the split. See
 *  {@link com.killer560.hub.i4sensors.AutoI4Feature}. */
public class AutoI4Tab extends BaseTab {

    public AutoI4Tab() {
        super("Auto i4");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    /** The card is ON while Auto i4 or I4 Leap is, OFF only when both are (they are separate features). */
    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Auto i4", "I4 Leap");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return widgets;
        }
        int y = contentY;
        I4SensorsConfig cfg = I4SensorsConfig.getInstance();
        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2aX = contentX;
        int col2bX = contentX + col2W + gap;

        widgets.add(com.killer560.hub.gui.SectionHeaders.row(contentX, y, contentWidth, "Auto i4", true));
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

            widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18,
                    Component.literal(shakeLabel(cfg)), cfg.getAimShakePercent() / 100.0) {
                @Override
                protected void updateMessage() {
                    setMessage(Component.literal(shakeLabel(cfg)));
                }

                @Override
                protected void applyValue() {
                    cfg.setAimShakePercent((int) Math.round(this.value * 100));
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

            widgets.add(onOffButton("Auto Stun Goldor", cfg::isStunGoldor, cfg::setStunGoldor, cfg::save, requestRebuild,
                    contentX, y, contentWidth, 18));
            y += 22;
            if (cfg.isStunGoldor()) {
                int max = I4SensorsConfig.MAX_STUN_OFFSET;
                widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, Component.literal(stunOffsetLabel(cfg)),
                        (cfg.getStunOffsetTicks() + max) / (2.0 * max)) {
                    @Override
                    protected void updateMessage() {
                        setMessage(Component.literal(stunOffsetLabel(cfg)));
                    }

                    @Override
                    protected void applyValue() {
                        cfg.setStunOffsetTicks((int) Math.round(this.value * 2 * max) - max);
                        saveOnRelease(() -> cfg.save());
                    }
                });
                y += 22;
            }
        }

        // i4 Leap Out (2026-09-15): its own section, independent of the general auto leaps (the reference AutoLeap port).
        y += 6;
        y = com.killer560.hub.fastleap.I4LeapSection.build(widgets, contentX, y, contentWidth, requestRebuild);

        dependents(widgets, requestRebuild, "Predictions", "Prefire Lead");
        return widgets;
    }

    private static String accuracyLabel(I4SensorsConfig cfg) {
        return "Shot Accuracy: " + cfg.getShotAccuracyPercent() + "%";
    }

    private static String stunOffsetLabel(I4SensorsConfig cfg) {
        int t = cfg.getStunOffsetTicks();
        return "Stun Release Offset: " + (t > 0 ? "+" : "") + t + " ticks";
    }

    private static String shakeLabel(I4SensorsConfig cfg) {
        return "Aim Shake: " + cfg.getAimShakePercent() + "%";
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
