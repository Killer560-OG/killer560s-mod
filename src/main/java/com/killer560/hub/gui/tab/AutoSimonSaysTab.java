package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.simonsays.SimonSaysConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Auto Simon Says: the cheat half of Simon Says (Trigger Bot, Auto Start, Auto Solve with Auto Restart). Only added to
 *  {@link DungeonTab} on the cheat build, so {@link FolderTab} draws its header red ({@link #isCheatOnly()}). Its features
 *  run on their own switch, whatever Simon Says itself is set to. */
public class AutoSimonSaysTab extends BaseTab implements KeyCaptureTab {

    private boolean capturingRestartKey = false;

    public AutoSimonSaysTab() {
        super("Auto Simon Says");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return widgets;
        }
        int y = contentY;
        SimonSaysConfig cfg = SimonSaysConfig.getInstance();
        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2aX = contentX;
        int col2bX = contentX + col2W + gap;

        // Auto Simon Says as a whole: first, so the card's switch is this one, and shown even while Simon Says is off.
        widgets.add(onOffButton("Auto Simon Says", cfg::isAutoSimonSaysEnabled, cfg::setAutoSimonSaysEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 24;
        if (!cfg.isAutoSimonSaysEnabled() && !isSearchScan()) {
            return widgets;
        }

        // One category per feature (Trigger Bot, Auto Start, Auto Solve), each cheat-only with its own red divider (SectionHeaders).

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Trigger Bot", true));
        y += 16;

        widgets.add(onOffButton("Trigger Bot", cfg::isTriggerBotEnabled, cfg::setTriggerBotEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;

        if (cfg.isTriggerBotEnabled() || isSearchScan()) {
            double triggerDelayNorm = cfg.getTriggerBotDelayMs() / (double) SimonSaysConfig.MAX_TRIGGER_BOT_DELAY_MS;
            widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18,
                    Component.literal("Trigger Bot Delay: " + cfg.getTriggerBotDelayMs() + " ms"), triggerDelayNorm) {
                @Override
                protected void updateMessage() {
                    setMessage(Component.literal("Trigger Bot Delay: " + cfg.getTriggerBotDelayMs() + " ms"));
                }

                @Override
                protected void applyValue() {
                    cfg.setTriggerBotDelayMs((int) Math.round(this.value * SimonSaysConfig.MAX_TRIGGER_BOT_DELAY_MS / 50.0) * 50);
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += 22;
        }

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Auto Start", true));
        y += 16;

        widgets.add(onOffButton("Auto Start", cfg::isAutoStartEnabled, cfg::setAutoStartEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 20;

        if (cfg.isAutoStartEnabled() || isSearchScan()) {
            double clicksNorm = cfg.getAutoStartClicks() / 20.0;
            widgets.add(new ThemedSliderButton(col2aX, y, col2W, 18,
                    Component.literal("Clicks: " + cfg.getAutoStartClicks()), clicksNorm) {
                @Override
                protected void updateMessage() {
                    setMessage(Component.literal("Clicks: " + cfg.getAutoStartClicks()));
                }

                @Override
                protected void applyValue() {
                    cfg.setAutoStartClicks((int) Math.round(this.value * 20));
                    saveOnRelease(() -> cfg.save());
                }
            });

            // Range is 1-20: 0 ticks isn't a real delay.
            double delayNorm = (cfg.getAutoStartClickDelayTicks() - 1) / 19.0;
            widgets.add(new ThemedSliderButton(col2bX, y, col2W, 18,
                    Component.literal("Delay: " + cfg.getAutoStartClickDelayTicks() + " ticks (" + cfg.getAutoStartClickDelayTicks() * 50 + " ms)"), delayNorm) {
                @Override
                protected void updateMessage() {
                    setMessage(Component.literal("Delay: " + cfg.getAutoStartClickDelayTicks() + " ticks (" + cfg.getAutoStartClickDelayTicks() * 50 + " ms)"));
                }

                @Override
                protected void applyValue() {
                    cfg.setAutoStartClickDelayTicks(1 + (int) Math.round(this.value * 19));
                    saveOnRelease(() -> cfg.save());
                }
            });
            // No Auto Start "Click Mode" button: it follows Auto Solve's Mode (Rotate = look only, No Rotate = aura), see
            // SimonSaysFeature#tickAutoStart. Open conflict: with Auto Solve off, SimonSaysFeature#rotateActive is always
            // false, so Auto Start always clicks aura-style and never touches the camera.
            y += 22;
        }

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Auto Solve", true));
        y += 16;

        widgets.add(onOffButton("Auto Solve", cfg::isAutoSolveEnabled, cfg::setAutoSolveEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;

        if (cfg.isAutoSolveEnabled() || isSearchScan()) {
            widgets.add(SettingsButtonWidget.cycling(rotateText(cfg), (btn, dir) -> {
                        cfg.setAutoSolveRotate(!cfg.isAutoSolveRotate());
                        cfg.save();
                        btn.setMessage(rotateText(cfg));
                        requestRebuild.run(); // Stim and Momentum show only in Rotate mode
                    }).bounds(col2aX, y, col2W, 18).build());

            // Alternative pacing: a flat, directly controllable delay instead of an overall-duration target.
            widgets.add(SettingsButtonWidget.cycling(pacingModeText(cfg), (btn, dir) -> {
                        cfg.setAutoSolveFixedDelayMode(!cfg.isAutoSolveFixedDelayMode());
                        cfg.save();
                        requestRebuild.run();
                    }).bounds(col2bX, y, col2W, 18).build());
            y += 22;

            if (cfg.isAutoSolveFixedDelayMode() || isSearchScan()) {
                double fixedDelayNorm = cfg.getAutoSolveFixedDelayMs() / 3000.0;
                widgets.add(new ThemedSliderButton(col2aX, y, col2W, 18,
                        Component.literal("Click Delay: " + cfg.getAutoSolveFixedDelayMs() + " ms"), fixedDelayNorm) {
                    @Override
                    protected void updateMessage() {
                        setMessage(Component.literal("Click Delay: " + cfg.getAutoSolveFixedDelayMs() + " ms"));
                    }

                    @Override
                    protected void applyValue() {
                        cfg.setAutoSolveFixedDelayMs((int) Math.round(this.value * 3000));
                        saveOnRelease(() -> cfg.save());
                    }
                });

                double randomNorm = cfg.getAutoSolveFixedDelayRandomMs() / (double) SimonSaysConfig.MAX_FIXED_DELAY_RANDOM_MS;
                widgets.add(new ThemedSliderButton(col2bX, y, col2W, 18,
                        Component.literal("Delay Randomization: " + cfg.getAutoSolveFixedDelayRandomMs() + " ms"), randomNorm) {
                    @Override
                    protected void updateMessage() {
                        setMessage(Component.literal("Delay Randomization: " + cfg.getAutoSolveFixedDelayRandomMs() + " ms"));
                    }

                    @Override
                    protected void applyValue() {
                        cfg.setAutoSolveFixedDelayRandomMs((int) Math.round(this.value * SimonSaysConfig.MAX_FIXED_DELAY_RANDOM_MS / 10.0) * 10);
                        saveOnRelease(() -> cfg.save());
                    }
                });
                y += 22;
            }
            if (!cfg.isAutoSolveFixedDelayMode() || isSearchScan()) {
                // Arms once per full device attempt and paces across the total of all rounds, so the target is the
                // time for the whole solve, not per round.
                int minTarget = SimonSaysConfig.MIN_CLICK_TIMER_TARGET_MS;
                int maxTarget = SimonSaysConfig.MAX_CLICK_TIMER_TARGET_MS;
                double targetNorm = (cfg.getClickTimerTargetMs() - (double) minTarget) / (maxTarget - minTarget);
                widgets.add(new ThemedSliderButton(col2aX, y, col2W, 18,
                        Component.literal("Timer Target: " + (cfg.getClickTimerTargetMs() / 100) / 10.0 + " s"), targetNorm) {
                    @Override
                    protected void updateMessage() {
                        setMessage(Component.literal("Timer Target: " + (cfg.getClickTimerTargetMs() / 100) / 10.0 + " s"));
                    }

                    @Override
                    protected void applyValue() {
                        cfg.setClickTimerTargetMs((int) Math.round(minTarget + this.value * (maxTarget - minTarget)));
                        saveOnRelease(() -> cfg.save());
                    }
                });

                double varianceNorm = cfg.getClickTimerVarianceMs() / (double) SimonSaysConfig.MAX_CLICK_TIMER_VARIANCE_MS;
                widgets.add(new ThemedSliderButton(col2bX, y, col2W, 18,
                        Component.literal("Variance: ±" + cfg.getClickTimerVarianceMs() + " ms"), varianceNorm) {
                    @Override
                    protected void updateMessage() {
                        setMessage(Component.literal("Variance: ±" + cfg.getClickTimerVarianceMs() + " ms"));
                    }

                    @Override
                    protected void applyValue() {
                        cfg.setClickTimerVarianceMs((int) Math.round(this.value * SimonSaysConfig.MAX_CLICK_TIMER_VARIANCE_MS));
                        saveOnRelease(() -> cfg.save());
                    }
                });
                y += 22;
            }

            // Stim and Momentum only move Rotate mode's aim, so only shown there.
            if (cfg.isAutoSolveRotate() || isSearchScan()) {
                widgets.add(onOffButton("Stim", cfg::isAutoSolveStim, cfg::setAutoSolveStim, cfg::save,
                        null, contentX, y, contentWidth, 18));
                y += 22;

                double momentumNorm = cfg.getAutoSolveMomentum() / (double) SimonSaysConfig.MAX_MOMENTUM;
                widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, momentumText(cfg), momentumNorm) {
                    @Override
                    protected void updateMessage() {
                        setMessage(momentumText(cfg));
                    }

                    @Override
                    protected void applyValue() {
                        // Steps of 10, so Off is easy to land on.
                        cfg.setAutoSolveMomentum((int) Math.round(this.value * 10) * 10);
                        saveOnRelease(() -> cfg.save());
                    }
                });
                y += 22;
            }

            // Auto Restart SS + Restart Key: nested under Auto Solve (the key only with Auto Restart on); the restart
            // trigger (SS-failure detection + the manual key) still fires independently of Auto Start's state.
            widgets.add(onOffButton("Auto Restart SS", cfg::getAutoRestartRaw, cfg::setAutoRestartEnabled, cfg::save,
                    requestRebuild, col2aX, y, col2W, 18));

            if (cfg.getAutoRestartRaw() || isSearchScan()) {
                Component restartKeyLabel = capturingRestartKey ? Component.literal("Press any key...") : restartKeyText(cfg);
                widgets.add(SettingsButtonWidget.builder(restartKeyLabel, btn -> {
                            capturingRestartKey = true;
                            btn.setMessage(Component.literal("Press any key..."));
                        }).bounds(col2bX, y, col2W, 18).build());
            }
            y += 22;
        }

        return widgets;
    }

    private static Component rotateText(SimonSaysConfig cfg) {
        return Component.literal(cfg.isAutoSolveRotate() ? "Mode: \u00a7bRotate" : "Mode: \u00a7bNo Rotate");
    }

    private static Component momentumText(SimonSaysConfig cfg) {
        int m = cfg.getAutoSolveMomentum();
        return Component.literal("Momentum: " + (m == 0 ? "§cOff" : "§b" + m + "%"));
    }

    private static Component pacingModeText(SimonSaysConfig cfg) {
        return Component.literal(cfg.isAutoSolveFixedDelayMode() ? "Pacing: \u00a7bFixed Delay" : "Pacing: \u00a7bTarget");
    }

    private static Component restartKeyText(SimonSaysConfig cfg) {
        String name = com.killer560.hub.util.KeyUtil.bindDisplayName(cfg.getRestartKeyCode());
        return Component.literal("Restart Key: \u00a7b" + name);
    }

    @Override
    public boolean isListeningForKey() {
        return capturingRestartKey;
    }

    @Override
    public void cancelKeyCapture() {
        capturingRestartKey = false;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        SimonSaysConfig cfg = SimonSaysConfig.getInstance();
        cfg.setRestartKeyCode(keyCode == com.killer560.hub.util.Keys.ESCAPE ? -1 : keyCode);
        capturingRestartKey = false;
        cfg.save();
    }
}
