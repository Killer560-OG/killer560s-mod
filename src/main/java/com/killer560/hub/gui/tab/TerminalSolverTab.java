package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.terminals.TerminalQolConfig;
import com.killer560.hub.terminals.TerminalSolverConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/** Terminal Solver settings: master toggle, a scale slider for the highlight overlay, a per-type toggle for each of the
 *  5 covered terminals, and Overlay Colors (one picker per drawing role, see {@link TerminalSolverConfig.OverlayColor},
 *  plus Reset Colors). Auto Terminals (cheat only) is its own {@link AutoTerminalTab}.
 *  <p>
 *  Terminal QoL ({@link com.killer560.hub.terminals.TerminalQolFeature}) lives here because it is terminal-scoped, but
 *  none of it touches the solver: every one works with the solver toggle off. All of it is legit-build behavior, so
 *  every header is the normal orange {@link SectionHeaders} one, not the cheat red. */
public class TerminalSolverTab extends BaseTab implements KeyCaptureTab {

    /** True while the Drop Key button is waiting for the next keypress - see {@link #onKeyCaptured}. */
    private boolean capturingDropKey = false;

    public TerminalSolverTab() {
        super("Terminal Solver");
    }

    @Override
    public boolean isListeningForKey() {
        return capturingDropKey;
    }

    /** The drop key can be a mouse button. */
    @Override
    public boolean supportsMouseCapture() {
        return true;
    }

    @Override
    public void onMouseCaptured(int button) {
        TerminalQolConfig cfg = TerminalQolConfig.getInstance();
        cfg.setDropKeyCode(com.killer560.hub.util.KeyUtil.codeForMouseButton(button));
        capturingDropKey = false;
        cfg.save();
    }

    @Override
    public void cancelKeyCapture() {
        capturingDropKey = false;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        TerminalQolConfig cfg = TerminalQolConfig.getInstance();
        // Escape clears the binding (as DoorHelpersTab does); -1 means unbound, so nothing can drop an item while a terminal is open.
        cfg.setDropKeyCode(keyCode == com.killer560.hub.util.Keys.ESCAPE ? -1 : keyCode);
        capturingDropKey = false;
        cfg.save();
    }

    /** Protection, Drop Key, Melody Keys and the completion hides run with the solver off (TerminalQolConfig). Several
     *  independent features side by side, so the card is ON while any is on (CLAUDE.md masterToggles rule). */
    @Override
    public java.util.List<com.killer560.hub.gui.SettingsButtonWidget> masterToggles(
            java.util.List<net.minecraft.client.gui.components.AbstractWidget> built) {
        return switchRows(built, "Terminal Solver", "Terminal Protection", "Terminal Drop Key", "Melody Keys", "Hide Completion Titles", "Hide Completion Chat",
                "Terminal Sounds", "Terminal Click Path");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;

        widgets.add(SettingsButtonWidget.builder(enabledText(), btn -> {
                    TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
                    cfg.setEnabled(!cfg.isEnabled());
                    cfg.save();
                    btn.setMessage(enabledText());
                    requestRebuild.run();
                }).bounds(contentX, y, 220, 20).build());
        y += 26;

        if (TerminalSolverConfig.getInstance().isEnabled() || isSearchScan()) {
            y = SlotStyleRows.add(widgets, com.killer560.hub.util.SlotHighlights.Layer.TERMINAL, contentX, y, 220);
            double scaleNormalized = (TerminalSolverConfig.getInstance().getScale() - TerminalSolverConfig.MIN_SCALE)
                    / (TerminalSolverConfig.MAX_SCALE - TerminalSolverConfig.MIN_SCALE);
            widgets.add(new ThemedSliderButton(contentX, y, 220, 20, scaleText(), scaleNormalized) {
                @Override
                protected void updateMessage() {
                    setMessage(scaleText());
                }

                @Override
                protected void applyValue() {
                    TerminalSolverConfig c = TerminalSolverConfig.getInstance();
                    float newScale = (float) (TerminalSolverConfig.MIN_SCALE
                            + this.value * (TerminalSolverConfig.MAX_SCALE - TerminalSolverConfig.MIN_SCALE));
                    c.setScale(newScale);
                    saveOnRelease(() -> c.save());
                }
            });
            y += 30;

            widgets.add(onOffButton("Custom GUI", () -> cfg().isCustomGuiEnabled(), v -> cfg().setCustomGuiEnabled(v), () -> cfg().save(),
                    null, contentX, y, 220, 20));
            y += 22;

            widgets.add(onOffButton("Panes", () -> cfg().isPanesEnabled(), v -> cfg().setPanesEnabled(v), () -> cfg().save(),
                    null, contentX, y, 220, 20));
            y += 24;

            widgets.add(onOffButton("Rubix", () -> cfg().isRubixEnabled(), v -> cfg().setRubixEnabled(v), () -> cfg().save(),
                    null, contentX, y, 220, 20));
            y += 24;

            widgets.add(onOffButton("Numbers", () -> cfg().isNumbersEnabled(), v -> cfg().setNumbersEnabled(v), () -> cfg().save(),
                    null, contentX, y, 220, 20));
            y += 24;

            widgets.add(onOffButton("Starts With", () -> cfg().isStartsWithEnabled(), v -> cfg().setStartsWithEnabled(v), () -> cfg().save(),
                    null, contentX, y, 220, 20));
            y += 24;

            widgets.add(onOffButton("Select", () -> cfg().isSelectEnabled(), v -> cfg().setSelectEnabled(v), () -> cfg().save(),
                    null, contentX, y, 220, 20));
            y += 24;

            // Melody has no solving logic of its own, but this still controls whether it is detected at all (Custom GUI's hide-inventory treatment).
            widgets.add(SettingsButtonWidget.builder(melodyText(), btn -> {
                        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
                        cfg.setMelodyEnabled(!cfg.isMelodyEnabled());
                        cfg.save();
                        btn.setMessage(melodyText());
                        requestRebuild.run();
                    }).bounds(contentX, y, 220, 20).build());
            y += 24;

            // Send coords on open Melody (took over from the Posmsg "Mel" preset); shown only while Melody detection is on, since that fires it.
            if (TerminalSolverConfig.getInstance().isMelodyEnabled() || isSearchScan()) {
                widgets.add(SettingsButtonWidget.builder(melodySendCoordsText(), btn -> {
                            TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
                            cfg.setMelodySendCoordsOnOpen(!cfg.isMelodySendCoordsOnOpen());
                            cfg.save();
                            btn.setMessage(melodySendCoordsText());
                        }).bounds(contentX, y, 220, 20).build());
                y += 24;
                widgets.add(SettingsButtonWidget.builder(melodySendProgressText(), btn -> {
                            TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
                            cfg.setMelodySendProgress(!cfg.isMelodySendProgress());
                            cfg.save();
                            btn.setMessage(melodySendProgressText());
                            requestRebuild.run();
                        }).bounds(contentX, y, 220, 20).build());
                y += 24;
                if (TerminalSolverConfig.getInstance().isMelodySendProgress() || isSearchScan()) {
                    y = boxLabelAbove(widgets, "Melody Message", contentX, y, 220);
                    com.killer560.hub.gui.CommitEditBox msg = new com.killer560.hub.gui.CommitEditBox(net.minecraft.client.Minecraft.getInstance().font, contentX, y, 220, 20,
                            Component.literal("Melody Message"));
                    msg.setMaxLength(120);
                    msg.setValue(TerminalSolverConfig.getInstance().getMelodyProgressMessage());
                    msg.applies(() -> {
                        TerminalSolverConfig c2 = TerminalSolverConfig.getInstance();
                        c2.setMelodyProgressMessage(msg.getValue());
                        c2.save();
                    });
                    widgets.add(msg);
                    y += 24;
                }
            }

            widgets.add(onOffButton("Numbers 3-Tier Reveal", () -> cfg().isNumbersThreeTierReveal(), v -> cfg().setNumbersThreeTierReveal(v), () -> cfg().save(),
                    null, contentX, y, 220, 20));
            y += 24;

            widgets.add(com.killer560.hub.gui.OverlayThemes.button(com.killer560.hub.gui.OverlayThemes.TERMINAL_SOLVER,
                    contentX, y, 220, 20));
            y += 26;

            y = buildColorSection(widgets, contentX, y, contentWidth, requestRebuild);
            TerminalSolverConfig c = TerminalSolverConfig.getInstance();
            dependents(widgets, requestRebuild, "Panes", c.isPanesEnabled(), "Panes Color");
            dependents(widgets, requestRebuild, "Numbers", c.isNumbersEnabled(), "Numbers 3-Tier Reveal", "Numbers Next Color",
                    "Numbers After Next Color", "Numbers 3rd Color");
            dependents(widgets, requestRebuild, "Numbers 3-Tier Reveal", c.isNumbersThreeTierReveal(), "Numbers 3rd Color");
            dependents(widgets, requestRebuild, "Starts With", c.isStartsWithEnabled(), "Starts With Color");
            dependents(widgets, requestRebuild, "Select", c.isSelectEnabled(), "Select All Color");
            dependents(widgets, requestRebuild, "Rubix", c.isRubixEnabled(), "Rubix Left Click Color", "Rubix Right Click Color",
                    "Rubix Count Text Color");
            dependents(widgets, requestRebuild, "Melody", c.isMelodyEnabled(), "Melody Endpoint Color", "Melody Moving Piece Color",
                    "Melody Button Color", "Melody Track Color");
            dependents(widgets, requestRebuild, "Custom GUI", c.isCustomGuiEnabled(), "Panel Background Color", "Panel Border Color",
                    "Rubix Count Text Color");
            dependents(widgets, requestRebuild, "Custom GUI", !c.isCustomGuiEnabled(), "Label Text Color");
        }

        y = buildQolSection(widgets, contentX, y, contentWidth, requestRebuild);

        return widgets;
    }

    private static TerminalSolverConfig cfg() {
        return TerminalSolverConfig.getInstance();
    }

    private static Component holdToClickText() {
        return Component.literal("Hold To Click: " + (TerminalSolverConfig.getInstance().isHoldToClickEnabledRaw() ? "§aON" : "§cOFF"));
    }

    /** An integer slider over [min, max] that saves on release. */
    private static ThemedSliderButton holdSlider(int x, int y, int width, int min, int max, java.util.function.IntSupplier get,
                                                 java.util.function.IntConsumer set, java.util.function.Supplier<Component> text) {
        return new ThemedSliderButton(x, y, width, 20, text.get(), (get.getAsInt() - min) / (double) (max - min)) {
            @Override
            protected void updateMessage() {
                setMessage(text.get());
            }

            @Override
            protected void applyValue() {
                set.accept((int) Math.round(min + this.value * (max - min)));
                saveOnRelease(() -> TerminalSolverConfig.getInstance().save());
            }
        };
    }

    /** Terminal QoL - Protection / Drop Key / Melody Keys / GUI Scale / Hide Completion. Each master toggle reveals its
     *  own sub-settings on a rebuild (the {@code DoorHelpersTab} collapse pattern). */
    private int buildQolSection(List<AbstractWidget> widgets, int contentX, int y, int contentWidth,
                                Runnable requestRebuild) {
        TerminalQolConfig cfg = TerminalQolConfig.getInstance();
        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2bX = contentX + col2W + gap;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Terminal QoL", false));
        y += 16;

        // Hold To Click (legit): repeats his own held left click on the slot under the cursor, only when the solver marks that slot correct.
        widgets.add(SettingsButtonWidget.builder(holdToClickText(), btn -> {
                    TerminalSolverConfig solver = TerminalSolverConfig.getInstance();
                    solver.setHoldToClickEnabled(!solver.isHoldToClickEnabledRaw());
                    solver.save();
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 24;
        if (TerminalSolverConfig.getInstance().isHoldToClickEnabledRaw() || isSearchScan()) {
            int half = (contentWidth - gap) / 2;
            widgets.add(holdSlider(contentX, y, half, TerminalSolverConfig.MIN_HOLD_FIRST_DELAY_MS, TerminalSolverConfig.MAX_HOLD_FIRST_DELAY_MS,
                    () -> TerminalSolverConfig.getInstance().getHoldToClickFirstDelayMs(),
                    v -> TerminalSolverConfig.getInstance().setHoldToClickFirstDelayMs(v),
                    () -> Component.literal("Hold First Delay: " + TerminalSolverConfig.getInstance().getHoldToClickFirstDelayMs() + " ms")));
            widgets.add(holdSlider(contentX + half + gap, y, half, TerminalSolverConfig.MIN_HOLD_REPEAT_MS, TerminalSolverConfig.MAX_HOLD_REPEAT_MS,
                    () -> TerminalSolverConfig.getInstance().getHoldToClickRepeatMs(),
                    v -> TerminalSolverConfig.getInstance().setHoldToClickRepeatMs(v),
                    () -> Component.literal("Hold Repeat: " + TerminalSolverConfig.getInstance().getHoldToClickRepeatMs() + " ms")));
            y += 24;
        }

        widgets.add(onOffButton("Terminal Protection", cfg::isProtectionEnabledRaw, cfg::setProtectionEnabled,
                cfg::save, requestRebuild, contentX, y, contentWidth, 20));
        y += 24;

        if (cfg.isProtectionEnabledRaw() || isSearchScan()) {
            int span = TerminalQolConfig.MAX_PROTECTION_MS - TerminalQolConfig.MIN_PROTECTION_MS;
            widgets.add(new ThemedSliderButton(contentX, y, col2W, 18, thresholdText(cfg),
                    (cfg.getProtectionThresholdMs() - TerminalQolConfig.MIN_PROTECTION_MS) / (double) span) {
                @Override
                protected void updateMessage() {
                    setMessage(thresholdText(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.setProtectionThresholdMs(
                            (int) Math.round(TerminalQolConfig.MIN_PROTECTION_MS + this.value * span));
                    saveOnRelease(() -> cfg.save());
                }
            });
            widgets.add(onOffButton("Subtract Ping", cfg::isProtectionSubtractPing, cfg::setProtectionSubtractPing,
                    cfg::save, null, col2bX, y, col2W, 18));
            y += 20;
        }

        widgets.add(onOffButton("Terminal Drop Key", cfg::isDropKeyEnabledRaw, cfg::setDropKeyEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 24;

        if (cfg.isDropKeyEnabledRaw() || isSearchScan()) {
            widgets.add(SettingsButtonWidget.builder(dropKeyText(cfg), btn -> {
                        capturingDropKey = true;
                        btn.setMessage(Component.literal("Press a key or button..."));
                    }).bounds(contentX, y, col2W, 18).build());
            y += 20;
        }

        widgets.add(onOffButton("Melody Keys", cfg::isMelodyKeysEnabledRaw, cfg::setMelodyKeysEnabled, cfg::save,
                null, contentX, y, contentWidth, 20));
        y += 22;

        int scaleSpan = TerminalQolConfig.MAX_GUI_SCALE - TerminalQolConfig.MIN_GUI_SCALE;
        widgets.add(new ThemedSliderButton(contentX, y, col2W, 18, terminalScaleText(cfg),
                (cfg.getTerminalGuiScaleRaw() - TerminalQolConfig.MIN_GUI_SCALE) / (double) scaleSpan) {
            @Override
            protected void updateMessage() {
                setMessage(terminalScaleText(cfg));
            }

            @Override
            protected void applyValue() {
                cfg.setTerminalGuiScale((int) Math.round(TerminalQolConfig.MIN_GUI_SCALE + this.value * scaleSpan));
                saveOnRelease(() -> cfg.save());
            }
        });
        widgets.add(new ThemedSliderButton(col2bX, y, col2W, 18, melodyScaleText(cfg),
                (cfg.getMelodyGuiScaleRaw() - TerminalQolConfig.MIN_GUI_SCALE) / (double) scaleSpan) {
            @Override
            protected void updateMessage() {
                setMessage(melodyScaleText(cfg));
            }

            @Override
            protected void applyValue() {
                cfg.setMelodyGuiScale((int) Math.round(TerminalQolConfig.MIN_GUI_SCALE + this.value * scaleSpan));
                saveOnRelease(() -> cfg.save());
            }
        });
        y += 20;

        widgets.add(onOffButton("Hide Completion Titles", cfg::isHideCompletionTitlesRaw, cfg::setHideCompletionTitles,
                cfg::save, requestRebuild, contentX, y, contentWidth, 20));
        y += 22;

        widgets.add(onOffButton("Hide Completion Chat", cfg::isHideCompletionChatRaw, cfg::setHideCompletionChat,
                cfg::save, requestRebuild, contentX, y, contentWidth, 20));
        y += 22;

        if (cfg.isHideCompletionTitlesRaw() || cfg.isHideCompletionChatRaw() || isSearchScan()) {
            widgets.add(onOffButton("Only Hide Others'", cfg::isHideCompletionOnlyOthers,
                    cfg::setHideCompletionOnlyOthers, cfg::save, null, contentX, y, contentWidth, 18));
            y += 22;
        }

        // Terminal Sounds and Terminal Click Path, legit: see terminals/TerminalExtras.
        widgets.add(onOffButton("Terminal Sounds", cfg::isTerminalSoundsRaw, cfg::setTerminalSounds, cfg::save,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 24;
        if (cfg.isTerminalSoundsRaw() || isSearchScan()) {
            widgets.add(soundCycler("Click Sound", cfg::getClickSound, cfg::setClickSound, cfg, contentX, y, col2W, requestRebuild));
            widgets.add(soundCycler("Complete Sound", cfg::getCompleteSound, cfg::setCompleteSound, cfg, col2bX, y, col2W, requestRebuild));
            y += 22;
            widgets.add(new ThemedSliderButton(contentX, y, col2W, 18, soundVolumeText(cfg), cfg.getSoundVolume() / 100.0) {
                @Override
                protected void updateMessage() {
                    setMessage(soundVolumeText(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.setSoundVolume((int) Math.round(this.value * 100));
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += 22;
        }

        widgets.add(onOffButton("Terminal Click Path", cfg::isClickPathRaw, cfg::setClickPath, cfg::save,
                null, contentX, y, contentWidth, 20));
        y += 24;

        return y;
    }

    /** A Terminal Sounds choice (clicksound/ClickSounds ids): left click forward, right click back, and the new one plays once. */
    private static AbstractWidget soundCycler(String label, java.util.function.Supplier<String> get,
                                              java.util.function.Consumer<String> set, TerminalQolConfig cfg,
                                              int x, int y, int width, Runnable requestRebuild) {
        return SettingsButtonWidget.cycling(Component.literal(label + ": " + com.killer560.hub.clicksound.ClickSounds.label(get.get())), (btn, dir) -> {
                    String next = com.killer560.hub.clicksound.ClickSounds.step(get.get(), dir);
                    set.accept(next);
                    cfg.save();
                    var preview = com.killer560.hub.clicksound.ClickSounds.make(next, cfg.getSoundVolume() / 100f);
                    if (preview != null) {
                        Minecraft.getInstance().getSoundManager().play(preview);
                    }
                    requestRebuild.run();
                }).bounds(x, y, width, 18).build();
    }

    private static Component soundVolumeText(TerminalQolConfig cfg) {
        return Component.literal("Sound Volume: " + cfg.getSoundVolume() + "%");
    }

    private static Component thresholdText(TerminalQolConfig cfg) {
        return Component.literal("Threshold: " + cfg.getProtectionThresholdMs() + " ms");
    }

    private static Component terminalScaleText(TerminalQolConfig cfg) {
        int v = cfg.getTerminalGuiScaleRaw();
        return Component.literal("Terminal Scale: " + (v == 0 ? "Auto" : String.valueOf(v)));
    }

    private static Component melodyScaleText(TerminalQolConfig cfg) {
        int v = cfg.getMelodyGuiScaleRaw();
        return Component.literal("Melody Scale: " + (v == 0 ? "Auto" : String.valueOf(v)));
    }

    private Component dropKeyText(TerminalQolConfig cfg) {
        if (capturingDropKey) {
            return Component.literal("Press a key or button...");
        }
        int key = cfg.getDropKeyCode();
        String name = key == -1 ? "Unbound" : com.killer560.hub.util.KeyUtil.bindDisplayName(key);
        return Component.literal("Drop Key: " + name);
    }

    /** One color-picker button per real drawing role: per-terminal-type highlights, then Melody's board palette, then
     *  the shared panel/text chrome. Each opens the {@link ColorPickerScreen} (live preview) and saves on every change.
     *  Single 220-wide column, since two 108-wide columns would clip labels like "Melody Moving Piece Color". */
    private static int buildColorSection(List<AbstractWidget> widgets, int contentX, int y, int contentWidth,
                                         Runnable requestRebuild) {
        Minecraft mc = Minecraft.getInstance();

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Overlay Colors", false));
        y += 14;

        TerminalSolverConfig.OverlayColor[] order = {
                TerminalSolverConfig.OverlayColor.PANES,
                TerminalSolverConfig.OverlayColor.STARTS_WITH,
                TerminalSolverConfig.OverlayColor.SELECT,
                TerminalSolverConfig.OverlayColor.NUMBERS_NEXT,
                TerminalSolverConfig.OverlayColor.NUMBERS_AFTER_NEXT,
                TerminalSolverConfig.OverlayColor.NUMBERS_THIRD,
                TerminalSolverConfig.OverlayColor.RUBIX_LEFT_CLICK,
                TerminalSolverConfig.OverlayColor.RUBIX_RIGHT_CLICK,
                TerminalSolverConfig.OverlayColor.MELODY_ENDPOINT,
                TerminalSolverConfig.OverlayColor.MELODY_MOVING,
                TerminalSolverConfig.OverlayColor.MELODY_BUTTON,
                TerminalSolverConfig.OverlayColor.MELODY_TRACK,
                TerminalSolverConfig.OverlayColor.PANEL_BACKGROUND,
                TerminalSolverConfig.OverlayColor.PANEL_BORDER,
                TerminalSolverConfig.OverlayColor.LABEL_TEXT,
                TerminalSolverConfig.OverlayColor.RUBIX_COUNT_TEXT,
        };

        for (TerminalSolverConfig.OverlayColor key : order) {
            widgets.add(colorButton(key, contentX, y, 220));
            y += 20;
        }
        y += 4;

        widgets.add(SettingsButtonWidget.builder(resetText(), btn -> {
                    TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
                    cfg.resetOverlayColors();
                    cfg.save();
                    // Full rebuild: every swatch must redraw in its restored color, and a button cannot reach its siblings' labels.
                    requestRebuild.run();
                }).bounds(contentX, y, 220, 20).build());
        y += 24;

        return y;
    }

    /** One color row. The swatch on the button label is redrawn live from the picker's own callback (see
     *  {@link ColorSwatch}), without a whole tab rebuild per drag. */
    private static AbstractWidget colorButton(TerminalSolverConfig.OverlayColor key, int x, int y, int width) {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        return SettingsButtonWidget.builder(ColorSwatch.label(key.label(), cfg.getOverlayColor(key)), btn -> {
                    Minecraft client = Minecraft.getInstance();
                    McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), key.label(),
                            cfg.getOverlayColor(key), key.defaultArgb(), argb -> {
                        cfg.setOverlayColor(key, argb);
                        cfg.save();
                        btn.setMessage(ColorSwatch.label(key.label(), cfg.getOverlayColor(key)));
                    }));
                }).bounds(x, y, width, 18).build();
    }

    /** The "already default" hint goes AFTER a colon on purpose: {@code SettingTooltips#key} cuts the label at the
     *  first ':', so the tooltip key stays "reset colors" in both states. */
    private static Component resetText() {
        return Component.literal("Reset Colors"
                + (TerminalSolverConfig.getInstance().isOverlayColorsDefault() ? ": §7default" : ""));
    }

    private static Component enabledText() {
        return Component.literal("Terminal Solver: "
                + (TerminalSolverConfig.getInstance().isEnabled() ? "§aON" : "§cOFF"));
    }

    private static Component scaleText() {
        return Component.literal(String.format("Highlight Scale: %.0f%%", TerminalSolverConfig.getInstance().getScale() * 100));
    }

    private static Component melodySendCoordsText() {
        return Component.literal("Send Mel Coords On Open: "
                + (TerminalSolverConfig.getInstance().isMelodySendCoordsOnOpen() ? "§aON" : "§cOFF"));
    }

    private static Component melodySendProgressText() {
        return Component.literal("Send Melody Progress: "
                + (TerminalSolverConfig.getInstance().isMelodySendProgress() ? "§aON" : "§cOFF"));
    }

    private static Component melodyText() {
        return Component.literal("Melody: " + (TerminalSolverConfig.getInstance().isMelodyEnabled() ? "§aON" : "§cOFF"));
    }

}
