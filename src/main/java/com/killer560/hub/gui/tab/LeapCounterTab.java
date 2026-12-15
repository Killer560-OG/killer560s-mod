package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.leapcounter.LeapCounterConfig;
import com.killer560.hub.leapcounter.LeapTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Leap Counter settings: how many teammates must leap to you per section before the alert fires
 * ({@link com.killer560.hub.leapcounter.LeapTracker}). Labels double as tooltip keys, so a few carry a prefix
 * ("Leap Alert Sound", "Counter HUD") to stay clear of keys other tabs own.
 */
public class LeapCounterTab extends BaseTab {

    public LeapCounterTab() {
        super("Leap Counter");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        LeapCounterConfig cfg = LeapCounterConfig.getInstance();
        Minecraft mc = Minecraft.getInstance();
        int[] y = {contentY};
        int gap = 8;
        int half = Math.max(100, (contentWidth - gap) / 2);
        int colB = contentX + half + gap;

        w.add(onOffButton("Leap Counter", cfg::getEnabledRaw, cfg::setEnabled, cfg::save,
                requestRebuild, contentX, y[0], contentWidth, 20));
        y[0] += 24;
        // Settings stay visible while the master is OFF so the counts can be set up before a run.

        // Per-section targets (0 = off).
        header(w, contentX, y, contentWidth, "Expected Leaps");
        countSlider(w, contentX, y[0], half, "S1 Leaps", cfg::getCountS1, cfg::setCountS1, cfg);
        countSlider(w, colB, y[0], half, "S2 Leaps", cfg::getCountS2, cfg::setCountS2, cfg);
        y[0] += 22;
        countSlider(w, contentX, y[0], half, "S3 Leaps", cfg::getCountS3, cfg::setCountS3, cfg);
        countSlider(w, colB, y[0], half, "S4 Leaps", cfg::getCountS4, cfg::setCountS4, cfg);
        y[0] += 22;
        countSlider(w, contentX, y[0], half, "Core Leaps", cfg::getCountCore, cfg::setCountCore, cfg);
        countSlider(w, colB, y[0], half, "Relic Leaps", cfg::getCountRelic, cfg::setCountRelic, cfg);
        y[0] += 24;

        header(w, contentX, y, contentWidth, "Counters");
        LeapTracker.Section[] sections = LeapTracker.Section.values();
        for (int i = 0; i < sections.length; i++) {
            LeapTracker.Section s = sections[i];
            toggle(w, i % 2 == 0 ? contentX : colB, y[0] + i / 2 * 22, half, s.label() + " Counter",
                    () -> cfg.isOn(s), v -> cfg.setOn(s, v), cfg);
        }
        y[0] += (sections.length + 1) / 2 * 22 + 2;

        header(w, contentX, y, contentWidth, "Detection");
        w.add(new ThemedSliderButton(contentX, y[0], half, 18, radiusText(cfg),
                (cfg.getRadius() - LeapCounterConfig.MIN_RADIUS)
                        / (LeapCounterConfig.MAX_RADIUS - LeapCounterConfig.MIN_RADIUS)) {
            @Override
            protected void updateMessage() {
                setMessage(radiusText(cfg));
            }

            @Override
            protected void applyValue() {
                cfg.setRadius((float) (LeapCounterConfig.MIN_RADIUS
                        + this.value * (LeapCounterConfig.MAX_RADIUS - LeapCounterConfig.MIN_RADIUS)));
                saveOnRelease(() -> cfg.save());
            }
        });
        w.add(new ThemedSliderButton(colB, y[0], half, 18, jumpText(cfg),
                (cfg.getJumpDistance() - LeapCounterConfig.MIN_JUMP_DISTANCE)
                        / (LeapCounterConfig.MAX_JUMP_DISTANCE - LeapCounterConfig.MIN_JUMP_DISTANCE)) {
            @Override
            protected void updateMessage() {
                setMessage(jumpText(cfg));
            }

            @Override
            protected void applyValue() {
                cfg.setJumpDistance((float) (LeapCounterConfig.MIN_JUMP_DISTANCE
                        + this.value * (LeapCounterConfig.MAX_JUMP_DISTANCE - LeapCounterConfig.MIN_JUMP_DISTANCE)));
                saveOnRelease(() -> cfg.save());
            }
        });
        y[0] += 24;

        // "Alert Sound" alone is already a tooltip key (Dungeon Alerts), hence the "Leap" prefix.
        header(w, contentX, y, contentWidth, "Alert");
        toggle(w, contentX, y[0], half, "Leap Alert Title", cfg::isAlert, cfg::setAlert, cfg);
        toggle(w, colB, y[0], half, "Leap Alert Sound", cfg::isSound, cfg::setSound, cfg);
        y[0] += 22;
        w.add(new StringWidget(contentX, y[0] + 4, contentWidth, 12, Component.literal("§7Alert Text (& color codes)"), mc.font));
        y[0] += 16;
        CommitEditBox text = new CommitEditBox(mc.font, contentX, y[0], contentWidth, 18, Component.literal("Alert Text"));
        text.setMaxLength(100);
        text.setValue(cfg.getAlertText());
        text.setResponder(value -> {
            cfg.setAlertText(value);
            cfg.save();
        });
        w.add(text);
        text.enterRunsResponder();
        y[0] += 24;

        // "HUD" alone is the Score Calculator's tooltip key.
        header(w, contentX, y, contentWidth, "Counter HUD");
        toggle(w, contentX, y[0], half, "Leap HUD", cfg::isHud, cfg::setHud, cfg);
        toggle(w, colB, y[0], half, "Show At Zero", cfg::isHudShowAtZero, cfg::setHudShowAtZero, cfg);
        y[0] += 24;
        hudTextRows(w, "leap_counter", "", true, contentX, contentWidth);
        dependents(w, requestRebuild, "Leap Counter", cfg.getEnabledRaw(), "*");
        dependents(w, requestRebuild, "Leap HUD", cfg.isHud(), "Show At Zero", "leap_counter", "HUD Text", "Text Shadow", "Background");
        dependents(w, requestRebuild, "Leap Alert Title", cfg.isAlert(), "Alert Text");
        return w;
    }

    private static Component radiusText(LeapCounterConfig cfg) {
        return Component.literal(String.format(Locale.US, "Leap Radius: %.1f", cfg.getRadius()));
    }

    private static Component jumpText(LeapCounterConfig cfg) {
        return Component.literal(String.format(Locale.US, "Jump Distance: %.0f", cfg.getJumpDistance()));
    }

    private static Component countText(String label, int value) {
        return Component.literal(label + ": " + (value <= 0 ? "§cOFF" : "§b" + value));
    }

    private static void countSlider(List<AbstractWidget> w, int x, int y, int width, String label,
                                    IntSupplier get, IntConsumer set, LeapCounterConfig cfg) {
        w.add(new ThemedSliderButton(x, y, width, 18, countText(label, get.getAsInt()),
                get.getAsInt() / (double) LeapCounterConfig.MAX_COUNT) {
            @Override
            protected void updateMessage() {
                setMessage(countText(label, get.getAsInt()));
            }

            @Override
            protected void applyValue() {
                set.accept((int) Math.round(this.value * LeapCounterConfig.MAX_COUNT));
                saveOnRelease(() -> cfg.save());
            }
        });
    }

    private static void header(List<AbstractWidget> w, int x, int[] y, int width, String title) {
        y[0] += 4;
        w.add(SectionHeaders.row(x, y[0], width, title, false));
        y[0] += 14;
    }

    private static void toggle(List<AbstractWidget> w, int x, int y, int width, String label,
                               Supplier<Boolean> get, Consumer<Boolean> set, LeapCounterConfig cfg) {
        w.add(SettingsButtonWidget.builder(onOff(label, get.get()), btn -> {
                    boolean now = !get.get();
                    set.accept(now);
                    cfg.save();
                    btn.setMessage(onOff(label, now));
                }).bounds(x, y, width, 18).build());
    }
}
