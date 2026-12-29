package com.killer560.hub.fastleap;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.fastleap.I4LeapConfig.BackupType;
import com.killer560.hub.fastleap.I4LeapConfig.TargetType;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.tab.BaseTab;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Settings UI for {@link I4LeapFeature} (placed in the Sharp Shooter (i4) tab). Labels only. */
public final class I4LeapSection {

    private static final int ROW = 18;
    private static final int GAP = 4;

    private I4LeapSection() {
    }

    public static int build(List<AbstractWidget> widgets, int x, int y, int width, Runnable requestRebuild) {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return y;
        }
        I4LeapConfig cfg = I4LeapConfig.getInstance();
        // cheat-only section -> red header (SectionHeaders rule)
        widgets.add(new StringWidget(x, y, width, 12, SectionHeaders.header("I4 Leap", true), Minecraft.getInstance().font));
        y += 14;

        widgets.add(SettingsButtonWidget.builder(FastLeapSection.onOff("I4 Leap", cfg.isEnabled()), btn -> {
            cfg.setEnabled(!cfg.isEnabled());
            cfg.save();
            requestRebuild.run();
        }).bounds(x, y, width, ROW).build());
        y += ROW + GAP;
        boolean scan = BaseTab.isSearchScan(); // the menu search finds the rows of every target
        if (!cfg.isEnabled() && !scan) {
            return y + 8;
        }

        int third = (width - GAP * 2) / 3;
        int lastW = width - (third + GAP) * 2;
        widgets.add(toggle(x, y, third, "Auto", cfg::isAuto, cfg::setAuto, cfg));
        widgets.add(toggle(x + third + GAP, y, third, "Fast Leap", cfg::isFastLeap, cfg::setFastLeap, cfg));
        widgets.add(toggle(x + (third + GAP) * 2, y, lastW, "Prevent Inputs", cfg::isPreventInputs, cfg::setPreventInputs, cfg));
        y += ROW + GAP;

        int half = (width - GAP) / 2;
        int rightX = x + half + GAP;
        int rightW = width - half - GAP;
        widgets.add(SettingsButtonWidget.cycling(Component.literal("Target: §6" + cfg.getTargetType().label), (btn, dir) -> {
            cfg.setTargetType(SettingsButtonWidget.step(cfg.getTargetType(), dir));
            cfg.save();
            requestRebuild.run();
        }).bounds(x, y, half, ROW).build());
        if (cfg.getTargetType() == TargetType.CLASS || scan) {
            widgets.add(FastLeapSection.classButton(rightX, y, rightW, "Class", cfg.getTargetClass(), c -> {
                cfg.setTargetClass(c);
                cfg.save();
            }));
        }
        if (cfg.getTargetType() == TargetType.PLAYER || scan) {
            widgets.add(FastLeapSection.editBox(rightX, y, rightW, cfg.getTargetName(), "Player", 16, v -> {
                cfg.setTargetName(v);
                cfg.save();
            }));
        }
        if (cfg.getTargetType() == TargetType.MELODY || scan) {
            y += ROW + GAP;
            widgets.add(SettingsButtonWidget.cycling(Component.literal("Backup: §6" + cfg.getBackupType().label), (btn, dir) -> {
                cfg.setBackupType(SettingsButtonWidget.step(cfg.getBackupType(), dir));
                cfg.save();
                requestRebuild.run();
            }).bounds(x, y, half, ROW).build());
            if (cfg.getBackupType() == BackupType.CLASS || scan) {
                widgets.add(FastLeapSection.classButton(rightX, y, rightW, "Backup Class", cfg.getBackupClass(), c -> {
                    cfg.setBackupClass(c);
                    cfg.save();
                }));
            }
            if (cfg.getBackupType() != BackupType.CLASS || scan) {
                widgets.add(FastLeapSection.editBox(rightX, y, rightW, cfg.getBackupName(), "Backup player", 16, v -> {
                    cfg.setBackupName(v);
                    cfg.save();
                }));
            }
        }
        y += ROW + GAP;
        return y + 8;
    }

    private interface Setter {
        void set(boolean v);
    }

    private static SettingsButtonWidget toggle(int x, int y, int w, String label, FastLeapSection.BoolGetter getter, Setter setter,
                                               I4LeapConfig cfg) {
        return SettingsButtonWidget.builder(FastLeapSection.onOff(label, getter.get()), btn -> {
            setter.set(!getter.get());
            cfg.save();
            btn.setMessage(FastLeapSection.onOff(label, getter.get()));
        }).bounds(x, y, w, ROW).build();
    }
}
