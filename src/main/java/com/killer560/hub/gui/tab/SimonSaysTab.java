package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.simonsays.SimonSaysConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/** Simon Says solver + automation settings, see {@link com.killer560.hub.simonsays.SimonSaysFeature}'s class doc for the
 *  device layout/detection logic. The cheat rows (Trigger Bot, Auto Start, Auto Solve) are in {@link AutoSimonSaysTab},
 *  one red divider per feature; Auto Restart SS/Restart Key nest under Auto Solve and draw only while it, and Auto
 *  Restart itself, are on. Column widths come from the real {@code contentWidth}, not a hardcoded 108px that clipped
 *  "Announce Progress: ON". */
public class SimonSaysTab extends BaseTab implements KeyCaptureTab {

    private boolean capturingAnnounceKey = false;

    public SimonSaysTab() {
        super("Simon Says");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        SimonSaysConfig cfg = SimonSaysConfig.getInstance();

        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2aX = contentX;
        int col2bX = contentX + col2W + gap;
        int col3W = (contentWidth - gap * 2) / 3;
        int col3aX = contentX;
        int col3bX = contentX + col3W + gap;
        int col3cX = contentX + (col3W + gap) * 2;

        if (masterClosed(widgets, "Simon Says", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 28;

        widgets.add(onOffButton("Show Highlights", cfg::isSolverEnabled, cfg::setSolverEnabled, cfg::save,
                null, col2aX, y, col2W, 18));

        widgets.add(onOffButton("Show Numbers", cfg::isNumberOverlay, cfg::setNumberOverlay, cfg::save,
                requestRebuild, col2bX, y, col2W, 18));
        y += 20;

        widgets.add(SettingsButtonWidget.cycling(styleText(cfg), (btn, dir) -> {
                    cfg.setStyle(nextStyle(dir, cfg.getStyle()));
                    cfg.save();
                    btn.setMessage(styleText(cfg));
                }).bounds(col2aX, y, col2W, 18).build());

        if (cfg.isNumberOverlay() || isSearchScan()) {
            double scaleNorm = (cfg.getNumberScale() - 0.25) / (3.0 - 0.25);
            widgets.add(new ThemedSliderButton(col2bX, y, col2W, 18,
                    Component.literal(String.format(java.util.Locale.US, "Scale: %.2fx", cfg.getNumberScale())), scaleNorm) {
                @Override
                protected void updateMessage() {
                    setMessage(Component.literal(String.format(java.util.Locale.US, "Scale: %.2fx", cfg.getNumberScale())));
                }

                @Override
                protected void applyValue() {
                    cfg.setNumberScale((float) (0.25 + this.value * (3.0 - 0.25)));
                    saveOnRelease(() -> cfg.save());
                }
            });
        }
        y += 20;

        // Opens a color-picker screen (hue bar, saturation/value square, alpha) rather than cycling a palette. Each button
        // captures a fresh Minecraft/Screen reference per press so re-opening after a rebuild points at the current screen.
        widgets.add(SettingsButtonWidget.builder(com.killer560.hub.gui.ColorSwatch.label("1st Color", cfg.getFirstColor()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "First Color",
                            cfg.getFirstColor(), SimonSaysConfig.DEFAULT_FIRST_COLOR, argb -> {
                        cfg.setFirstColor(argb);
                        cfg.save();
                    }));
                }).bounds(col3aX, y, col3W, 18).build());

        widgets.add(SettingsButtonWidget.builder(com.killer560.hub.gui.ColorSwatch.label("2nd Color", cfg.getSecondColor()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Second Color",
                            cfg.getSecondColor(), SimonSaysConfig.DEFAULT_SECOND_COLOR, argb -> {
                        cfg.setSecondColor(argb);
                        cfg.save();
                    }));
                }).bounds(col3bX, y, col3W, 18).build());

        widgets.add(SettingsButtonWidget.builder(com.killer560.hub.gui.ColorSwatch.label("3rd Color", cfg.getThirdColor()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Third Color+",
                            cfg.getThirdColor(), SimonSaysConfig.DEFAULT_THIRD_COLOR, argb -> {
                        cfg.setThirdColor(argb);
                        cfg.save();
                    }));
                }).bounds(col3cX, y, col3W, 18).build());
        y += 30;

        widgets.add(onOffButton("Prevent Misclicks", cfg::isPreventMisclicksEnabled, cfg::setPreventMisclicksEnabled,
                cfg::save, null, contentX, y, contentWidth, 18));
        y += 28;

        widgets.add(onOffButton("Announce Progress", cfg::isAnnounceProgress, cfg::setAnnounceProgress, cfg::save,
                null, col2aX, y, col2W, 18));

        widgets.add(onOffButton("Party Tracker", cfg::isPartyProgressTrackerEnabled,
                cfg::setPartyProgressTrackerEnabled, cfg::save, null, col2bX, y, col2W, 18));
        y += 22;

        Component keyLabel = capturingAnnounceKey ? Component.literal("Press any key...") : announceKeyText(cfg);
        widgets.add(SettingsButtonWidget.builder(keyLabel, btn -> {
                    capturingAnnounceKey = true;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(col2aX, y, col2W, 18).build());

        widgets.add(onOffButton("Auto Message", cfg::isAutoSendResetMessage, cfg::setAutoSendResetMessage, cfg::save,
                null, col2bX, y, col2W, 18));
        y += 20;

        y = boxLabelAbove(widgets, "Reset Message", contentX, y, contentWidth);
        CommitEditBox resetMsgField = new CommitEditBox(Minecraft.getInstance().font, contentX, y, contentWidth, 18,
                Component.literal("Reset Message"));
        resetMsgField.setMaxLength(100);
        resetMsgField.setValue(cfg.getResetMessageText());
        resetMsgField.setResponder(text -> {
            cfg.setResetMessageText(text);
            cfg.save();
        });
        widgets.add(resetMsgField);
        resetMsgField.enterRunsResponder();
        y += 30;

        dependents(widgets, requestRebuild, "Show Highlights", cfg.isSolverEnabled(), "Style");
        dependents(widgets, requestRebuild, "Show Highlights|Show Numbers", cfg.isSolverEnabled() || cfg.isNumberOverlay(), "1st Color", "2nd Color", "3rd Color");
        // The Announce Key sends the same text.
        dependents(widgets, requestRebuild, "Auto Message", cfg.isAutoSendResetMessage()
                || cfg.getAnnounceKeyCode() != com.killer560.hub.util.KeyUtil.NONE, "Reset Message");
        return widgets;
    }

    private static SimonSaysConfig.Style nextStyle(int dir, SimonSaysConfig.Style style) {
        return SettingsButtonWidget.step(style, dir);
    }

    private static Component styleText(SimonSaysConfig cfg) {
        return Component.literal("Style: " + switch (cfg.getStyle()) {
            case FILLED -> "Filled";
            case OUTLINE -> "Outline";
            case FILLED_OUTLINE -> "Filled+Outline";
        });
    }

    private static Component announceKeyText(SimonSaysConfig cfg) {
        String name = com.killer560.hub.util.KeyUtil.bindDisplayName(cfg.getAnnounceKeyCode());
        return Component.literal("Announce Key: §b" + name);
    }

    @Override
    public boolean isListeningForKey() {
        return capturingAnnounceKey;
    }

    @Override
    public void cancelKeyCapture() {
        capturingAnnounceKey = false;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        SimonSaysConfig cfg = SimonSaysConfig.getInstance();
        int code = keyCode == com.killer560.hub.util.Keys.ESCAPE ? -1 : keyCode;
        cfg.setAnnounceKeyCode(code);
        capturingAnnounceKey = false;
        cfg.save();
    }
}
