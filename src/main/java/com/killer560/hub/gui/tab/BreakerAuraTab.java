package com.killer560.hub.gui.tab;

import com.killer560.hub.util.ExternalOpen;
import com.killer560.hub.dungeonextras.BreakerAuraConfigScreen;
import com.killer560.hub.dungeonextras.BreakerAuraStore;
import com.killer560.hub.dungeonextras.DungeonExtrasConfig;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/** Breaker Aura (cheat only); shares {@link DungeonExtrasConfig} with {@link CustomMageBeamTab} and {@link AutoDialogueTab}. */
public class BreakerAuraTab extends BaseTab implements KeyCaptureTab {

    /** Non-zero while the Pick Block key is being captured - same pattern as AbilityKeybindsTab. */
    private int capturing = 0;

    @Override
    public boolean isListeningForKey() {
        return capturing != 0;
    }

    @Override
    public void cancelKeyCapture() {
        capturing = 0;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        applyCapture(keyCode == com.killer560.hub.util.Keys.ESCAPE
                ? com.killer560.hub.util.KeyUtil.NONE : keyCode);
    }

    public boolean supportsMouseCapture() {
        return true;
    }

    public void onMouseCaptured(int button) {
        if (com.killer560.hub.modules.Modules.installed("abilitykeybinds")) {
            applyCapture(com.killer560.hub.abilitykeybinds.AbilityKeybindsConfig.codeForMouseButton(button));
        }
    }

    private void applyCapture(int code) {
        DungeonExtrasConfig cfg = DungeonExtrasConfig.getInstance();
        if (capturing == 1) {
            cfg.setBreakerAuraSelectKey(code);
        }
        capturing = 0;
        cfg.save();
    }

    public BreakerAuraTab() {
        super("Breaker Aura");
    }

    /** Only added to its category behind {@code BuildVariant.CHEAT_FEATURES_ENABLED} - red title. */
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
        DungeonExtrasConfig cfg = DungeonExtrasConfig.getInstance();
        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2bX = contentX + col2W + gap;
        int y = contentY;

        widgets.add(onOffButton("Breaker Aura", cfg::isBreakerAuraEnabledRaw, cfg::setBreakerAuraEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 24;

        // Swappable configs, same row order as AP3's; offered even with the aura OFF, since the wall and its saved set are
        // picked before switching it on.
        widgets.add(SettingsButtonWidget.builder(Component.literal("Choose Breaker Aura Config: §6"
                        + cfg.getBreakerAuraConfigFile()), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new BreakerAuraConfigScreen(McCompat.screen(client)));
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 24;
        widgets.add(SettingsButtonWidget.builder(Component.literal("Open Breaker Aura Folder"), btn -> openFolder())
                .bounds(contentX, y, col2W, 20).build());
        widgets.add(SettingsButtonWidget.builder(Component.literal("Reload Breaker Aura Picks"), btn -> {
                    BreakerAuraStore.reload();
                    requestRebuild.run();
                }).bounds(col2bX, y, col2W, 20).build());
        y += 24;

        // The pick key is offered even with the aura OFF: killer560 picks the wall first and switches it on after.
        widgets.add(SettingsButtonWidget.builder(
                capturing == 1 ? Component.literal("Press any key...")
                        : Component.literal("Pick Block Key: "
                                + com.killer560.hub.util.KeyUtil.bindDisplayName(cfg.getBreakerAuraSelectKey())),
                btn -> {
                    capturing = 1;
                    btn.setMessage(Component.literal("Press any key..."));
                }).bounds(contentX, y, col2W, 18)
                .build());
        int picked = BreakerAuraStore.getInstance().pickedKeys().size();
        // A second screen asks first: one stray click used to wipe a whole wall of picks.
        widgets.add(SettingsButtonWidget.builder(
                Component.literal("Clear Picked: " + picked), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    net.minecraft.client.gui.screens.Screen parent = McCompat.screen(client);
                    McCompat.setScreen(client, new net.minecraft.client.gui.screens.ConfirmScreen(yes -> {
                        if (yes) {
                            com.killer560.hub.dungeonextras.BreakerAuraFeature.clearSelection();
                        }
                        McCompat.setScreen(client, parent);
                    }, Component.literal("Clear all picked breaker blocks?"),
                            Component.literal("This removes all " + picked + " picked block(s) in "
                                    + cfg.getBreakerAuraConfigFile() + ". It cannot be undone.")));
                }).bounds(col2bX, y, col2W, 18)
                .build());
        y += 22;

        // Edit Mode follows the pick key and is offered with the aura off too.
        widgets.add(SettingsButtonWidget.builder(onOff("Edit Mode", cfg.isBreakerAuraEditMode()),
                btn -> {
                    cfg.setBreakerAuraEditMode(!cfg.isBreakerAuraEditMode());
                    cfg.save();
                    btn.setMessage(onOff("Edit Mode", cfg.isBreakerAuraEditMode()));
                }).bounds(contentX, y, col2W, 18)
                .build());
        widgets.add(onOffButton("Pause In Edit Mode", cfg::isBreakerAuraRespectEditMode,
                cfg::setBreakerAuraRespectEditMode, cfg::save, null, col2bX, y, col2W, 18));
        y += 22;

        if (!cfg.isBreakerAuraEnabledRaw() && !isSearchScan()) {
            return widgets;
        }

        // The slider spans 1.0 to the measured limit: above it the server refuses the break.
        final double reachMin = 1.0;
        final double reachSpan = com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH - reachMin;
        widgets.add(new ThemedSliderButton(contentX, y, col2W, 18, reachText(cfg),
                (cfg.getBreakerAuraReach() - reachMin) / reachSpan) {
            @Override
            protected void updateMessage() {
                setMessage(reachText(cfg));
            }

            @Override
            protected void applyValue() {
                cfg.setBreakerAuraReach(Math.round((reachMin + this.value * reachSpan) * 10.0) / 10.0);
                saveOnRelease(() -> cfg.save());
            }
        });
        // Cooldown beside Reach, then the switches two to a row. Every row steps down by one row height and never back up:
        // side-steps left two controls on one rectangle, where the pane draws the later one but gives the press to the earlier.
        // Cooldown is 0..20: 0 (no cooldown) is the field's default and must be reachable.
        widgets.add(new ThemedSliderButton(col2bX, y, col2W, 18, cooldownText(cfg),
                cfg.getBreakerAuraCooldownTicks() / 20.0) {
            @Override
            protected void updateMessage() {
                setMessage(cooldownText(cfg));
            }

            @Override
            protected void applyValue() {
                cfg.setBreakerAuraCooldownTicks((int) Math.round(this.value * 20));
                saveOnRelease(() -> cfg.save());
            }
        });
        y += 20;

        // Legit Multi Break: every block in reach back to back, one a tick, flags no GrimAC check. Burst: the old one-tick
        // burst, labeled as flagging. Each setter turns the other off, so both rebuild the tab.
        widgets.add(onOffButton("Zero Ping", cfg::isBreakerAuraZeroPingRaw, cfg::setBreakerAuraZeroPing, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 20;
        widgets.add(onOffButton("Legit Multi Break", cfg::isBreakerAuraMultiBreak, cfg::setBreakerAuraMultiBreak, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 20;
        widgets.add(onOffButton("Burst Multi Break (flags Grim)", cfg::isBreakerAuraBurstMultiBreakRaw,
                cfg::setBreakerAuraBurstMultiBreak, cfg::save, requestRebuild, contentX, y, contentWidth, 18));
        y += 20;
        widgets.add(onOffButton("Triggerbot", cfg::isBreakerAuraTriggerbotRaw, cfg::setBreakerAuraTriggerbot, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 20;

        // How the picks are drawn: Highlight (depth-tested) or Waypoint (through walls, out to render distance), each as Outline / Fill / Filled Outline.
        widgets.add(SettingsButtonWidget.cycleEnum(() -> displayText(cfg), cfg::getBreakerAuraDisplay, cfg::setBreakerAuraDisplay, cfg::save).bounds(contentX, y, col2W, 18).build());
        widgets.add(SettingsButtonWidget.cycleEnum(() -> styleText(cfg), cfg::getBreakerAuraStyle, cfg::setBreakerAuraStyle, cfg::save).bounds(col2bX, y, col2W, 18).build());
        y += 20;
        widgets.add(onOffButton("Precise Outline", cfg::isBreakerAuraPrecise, cfg::setBreakerAuraPrecise, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 20;

        widgets.add(onOffButton("Auto Swap", cfg::isBreakerAuraAutoSwap, cfg::setBreakerAuraAutoSwap, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 20;

        if (cfg.isBreakerAuraAutoSwap() || isSearchScan()) {
            widgets.add(new ThemedSliderButton(contentX, y, col2W, 18, swapDelayText(cfg),
                    (cfg.getBreakerAuraSwapDelayTicks() - 1) / 19.0) {
                @Override
                protected void updateMessage() {
                    setMessage(swapDelayText(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.setBreakerAuraSwapDelayTicks((int) Math.round(1 + this.value * 19));
                    saveOnRelease(() -> cfg.save());
                }
            });
            widgets.add(onOffButton("Swap Back", cfg::isBreakerAuraSwapBack, cfg::setBreakerAuraSwapBack, cfg::save,
                    requestRebuild, col2bX, y, col2W, 18));
            y += 20;

            if (cfg.isBreakerAuraSwapBack() || isSearchScan()) {
                widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, swapBackText(cfg),
                        (cfg.getBreakerAuraSwapBackIdleTicks() - 5) / 95.0) {
                    @Override
                    protected void updateMessage() {
                        setMessage(swapBackText(cfg));
                    }

                    @Override
                    protected void applyValue() {
                        cfg.setBreakerAuraSwapBackIdleTicks((int) Math.round(5 + this.value * 95));
                        saveOnRelease(() -> cfg.save());
                    }
                });
                y += 20;
            }
        }
        // The config picker's Theme.
        com.killer560.hub.gui.ScreenThemes.append(widgets, BreakerAuraConfigScreen.THEME_ID, contentX, contentWidth, y);

        dependents(widgets, requestRebuild, "Legit Multi Break", cfg.isBreakerAuraMultiBreak(), "Burst Multi Break (flags Grim)");
        dependents(widgets, requestRebuild, "Edit Mode", cfg.isBreakerAuraEditMode(), "Pause In Edit Mode");
        return widgets;
    }

    private static Component reachText(DungeonExtrasConfig cfg) {
        return Component.literal(String.format(java.util.Locale.US, "Reach: %.1f", cfg.getBreakerAuraReach()));
    }

    private static Component swapDelayText(DungeonExtrasConfig cfg) {
        return Component.literal("Swap Delay: " + cfg.getBreakerAuraSwapDelayTicks() + " ticks");
    }

    private static Component swapBackText(DungeonExtrasConfig cfg) {
        return Component.literal("Swap Back After: " + cfg.getBreakerAuraSwapBackIdleTicks() + " idle ticks");
    }

    private static Component cooldownText(DungeonExtrasConfig cfg) {
        return Component.literal("Cooldown: " + cfg.getBreakerAuraCooldownTicks() + " ticks");
    }

    private static Component displayText(DungeonExtrasConfig cfg) {
        return Component.literal("Display: §6" + cfg.getBreakerAuraDisplay().label);
    }

    private static Component styleText(DungeonExtrasConfig cfg) {
        return Component.literal("Box Style: §6" + cfg.getBreakerAuraStyle().label);
    }

    /** Mirrors {@code Ap3Tab#openFolder}: creates the folder first, since opening a missing directory silently does nothing. */
    private static void openFolder() {
        try {
            Path dir = BreakerAuraStore.directory();
            Files.createDirectories(dir);
            ExternalOpen.path(dir);
        } catch (Exception ignored) {
        }
    }
}
