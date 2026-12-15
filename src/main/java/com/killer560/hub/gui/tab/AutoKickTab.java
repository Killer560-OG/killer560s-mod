package com.killer560.hub.gui.tab;

import com.killer560.hub.autokick.AutoKickApi;
import com.killer560.hub.autokick.AutoKickConfig;
import com.killer560.hub.autokick.AutoKickConfig.Floor;
import com.killer560.hub.autokick.AutoKickConfig.FloorSource;
import com.killer560.hub.autokick.AutoKickConfig.TimeMode;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Auto Kick: Party Finder only. See {@code autokick.AutoKickFeature} for the logic: a joiner whose S+ (or S, per Time Mode)
 * personal best on the queued floor is slower than that floor's slider is kicked. Time Mode: S+ / S / S+ else S.
 * Floor Source: Detect Queued / Last Run / Fixed.
 */
public class AutoKickTab extends BaseTab {

    public AutoKickTab() {
        super("Auto Kick");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        AutoKickConfig cfg = AutoKickConfig.getInstance();
        int gap = 8;
        int colW = (contentWidth - gap) / 2;
        int colBX = contentX + colW + gap;
        int y = contentY;

        if (masterClosed(widgets, "Auto Kick", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        // Party Finder only; no Action Mode: a joiner who misses the time is kicked.
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Action", false));
        y += 16;
        widgets.add(SettingsButtonWidget.cycling(timeModeText(cfg.getTimeMode()), (btn, dir) -> {
                    cycleTimeMode(cfg, dir);
                    btn.setMessage(timeModeText(cfg.getTimeMode()));
                }).bounds(contentX, y, colW, 18).build());
        y += 22;
        // The Fixed Floor row only matters (and only shows) when the Floor Source is Fixed.
        widgets.add(SettingsButtonWidget.cycling(floorSourceText(cfg.getFloorSource()), (btn, dir) -> {
                    cycleFloorSource(cfg, dir);
                    requestRebuild.run();
                }).bounds(contentX, y, colW, 18).build());
        if (cfg.getFloorSource() == FloorSource.FIXED) {
            widgets.add(SettingsButtonWidget.cycling(fixedFloorText(cfg.getQueueFloor()), (btn, dir) -> {
                        cycleFixedFloor(cfg, dir);
                        btn.setMessage(fixedFloorText(cfg.getQueueFloor()));
                    }).bounds(colBX, y, colW, 18).build());
        }
        y += 26;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Slowest Time Allowed", false));
        y += 16;

        widgets.add(SettingsButtonWidget.builder(Component.literal("Populate My Times From API"), btn -> {
                    btn.active = false;
                    ModChat.send("Auto Kick", ModChat.text("Looking up your dungeon clear times..."));
                    AutoKickApi.populate("").whenComplete((result, error) -> Minecraft.getInstance().execute(() -> {
                        if (error != null) {
                            ModChat.send("Auto Kick", ModChat.bad(ProfileViewerApi.messageFor(error)));
                        } else {
                            ModChat.send("Auto Kick",
                                    ModChat.text("Set "), ModChat.value(String.valueOf(result.floorsSet())),
                                    ModChat.text(" floor time(s) to your S+ personal best + 20 s."));
                        }
                        requestRebuild.run();
                    }));
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;

        // Two headed groups (Master Mode and regular), each floor with its own switch at the row's left: OFF and Auto Kick
        // never judges or kicks anyone for that floor.
        Floor[] floors = Floor.values();
        int switchW = 50;
        int sliderX = contentX + switchW + 4;
        int sliderW = Math.max(40, contentWidth - switchW - 4);
        for (boolean master : new boolean[]{false, true}) {
            widgets.add(SectionHeaders.row(contentX, y, contentWidth, master ? "Master Mode" : "Normal Floors", false));
            y += 16;
            for (Floor f : floors) {
                if (f.master() != master) {
                    continue;
                }
                widgets.add(onOffButton(f.name(), () -> cfg.isFloorEnabled(f), v -> cfg.setFloorEnabled(f, v), cfg::save,
                        null, contentX, y, switchW, 18));
                widgets.add(floorSlider(cfg, f, sliderX, y, sliderW));
                y += 22;
            }
            y += 4;
        }

        dependents(widgets, requestRebuild, "F1", "Floor 1");
        dependents(widgets, requestRebuild, "F2", "Floor 2");
        dependents(widgets, requestRebuild, "F3", "Floor 3");
        dependents(widgets, requestRebuild, "F4", "Floor 4");
        dependents(widgets, requestRebuild, "F5", "Floor 5");
        dependents(widgets, requestRebuild, "F6", "Floor 6");
        dependents(widgets, requestRebuild, "F7", "Floor 7");
        dependents(widgets, requestRebuild, "M1", "Master 1");
        dependents(widgets, requestRebuild, "M2", "Master 2");
        dependents(widgets, requestRebuild, "M3", "Master 3");
        dependents(widgets, requestRebuild, "M4", "Master 4");
        dependents(widgets, requestRebuild, "M5", "Master 5");
        dependents(widgets, requestRebuild, "M6", "Master 6");
        dependents(widgets, requestRebuild, "M7", "Master 7");
        return widgets;
    }

    private static void cycleTimeMode(AutoKickConfig cfg, int direction) {
        TimeMode[] modes = TimeMode.values();
        cfg.setTimeMode(modes[Math.floorMod(cfg.getTimeMode().ordinal() + direction, modes.length)]);
        cfg.save();
    }

    private static Component timeModeText(TimeMode mode) {
        return Component.literal("Judge By: §6" + mode.label());
    }

    private static void cycleFloorSource(AutoKickConfig cfg, int direction) {
        FloorSource[] sources = FloorSource.values();
        cfg.setFloorSource(sources[Math.floorMod(cfg.getFloorSource().ordinal() + direction, sources.length)]);
        cfg.save();
    }

    private static Component floorSourceText(FloorSource source) {
        return Component.literal("Floor Source: §6" + source.label());
    }

    private static void cycleFixedFloor(AutoKickConfig cfg, int direction) {
        Floor[] floors = Floor.values();
        cfg.setQueueFloor(floors[Math.floorMod(cfg.getQueueFloor().ordinal() + direction, floors.length)]);
        cfg.save();
    }

    private static Component fixedFloorText(Floor floor) {
        return Component.literal("Fixed Floor: §6" + floor.label());
    }

    /** 30 s up to the floor's own top (4 min; F7 6 min, M7 7 min), in 5 s steps. */
    private static AbstractWidget floorSlider(AutoKickConfig cfg, Floor floor, int x, int y, int w) {
        int min = AutoKickConfig.MIN_TARGET_SECONDS;
        int max = floor.maxSeconds();
        double normalized = (cfg.getTargetSeconds(floor) - min) / (double) (max - min);
        return new ThemedSliderButton(x, y, w, 18, floorText(floor, cfg.getTargetSeconds(floor)), normalized) {
            @Override
            protected void updateMessage() {
                setMessage(floorText(floor, cfg.getTargetSeconds(floor)));
            }

            @Override
            protected void applyValue() {
                int step = AutoKickConfig.SLIDER_STEP_SECONDS;
                int secs = (int) (Math.round((min + this.value * (max - min)) / (double) step) * step);
                cfg.setTargetSeconds(floor, secs);
                saveOnRelease(() -> cfg.save());
            }
        };
    }

    private static Component floorText(Floor floor, int seconds) {
        return Component.literal(floor.label() + ": §6" + mmSs(seconds));
    }

    private static String mmSs(int seconds) {
        int m = seconds / 60;
        int s = seconds % 60;
        return String.format(Locale.US, "%d:%02d", m, s);
    }
}
