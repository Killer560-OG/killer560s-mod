package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.ragaxe.RagAxeConfig;
import com.killer560.hub.ragaxe.RagAxePrompt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Rag Axe settings: Ragnarock cast detection, the channel/buff/cooldown timers and the "rag now" prompts (see
 *  {@link com.killer560.hub.ragaxe.RagAxeFeature} and {@link RagAxePrompt}). Master and prompts ship OFF. Informational only. */
public class RagAxeTab extends BaseTab {

    public RagAxeTab() {
        super("Rag Axe");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        RagAxeConfig cfg = RagAxeConfig.getInstance();
        int[] y = {contentY};
        int gap = 8;
        int half = Math.max(100, (contentWidth - gap) / 2);
        int colB = contentX + half + gap;

        header(w, contentX, y, contentWidth, "Rag Axe");
        master(w, contentX, y, contentWidth, "Rag Axe", cfg::isEnabled, cfg::setEnabled, cfg, requestRebuild);

        if (!cfg.isEnabled() && !isSearchScan()) {
            return w;
        }

        header(w, contentX, y, contentWidth, "Cast");
        toggle(w, contentX, y[0], half, "Cast Alert", cfg::isCastAlert, cfg::setCastAlert, cfg);
        toggle(w, colB, y[0], half, "Cancel Alert", cfg::isCancelAlert, cfg::setCancelAlert, cfg);
        y[0] += 22;
        toggle(w, contentX, y[0], half, "Strength Message", cfg::isStrengthMessage, cfg::setStrengthMessage, cfg);
        toggle(w, colB, y[0], half, "Announce in Party", cfg::isAnnounceStrength, cfg::setAnnounceStrength, cfg);
        y[0] += 22;
        toggle(w, contentX, y[0], contentWidth, "Sound Is Buff Start", cfg::isSoundIsBuffStart, cfg::setSoundIsBuffStart, cfg);
        y[0] += 26;

        header(w, contentX, y, contentWidth, "Timers");
        toggle(w, contentX, y[0], half, "Channel Countdown", cfg::isChannelTimer, cfg::setChannelTimer, cfg);
        toggle(w, colB, y[0], half, "Buff Countdown", cfg::isBuffTimer, cfg::setBuffTimer, cfg);
        y[0] += 22;
        toggle(w, contentX, y[0], half, "Cooldown Countdown", cfg::isCooldownTimer, cfg::setCooldownTimer, cfg);
        y[0] += 22;
        toggle(w, contentX, y[0], half, "Buff Ended Alert", cfg::isEndAlert, cfg::setEndAlert, cfg);
        toggle(w, colB, y[0], half, "Off Cooldown Alert", cfg::isReadyAlert, cfg::setReadyAlert, cfg);
        y[0] += 24;

        header(w, contentX, y, contentWidth, "Rag Prompts");
        toggle(w, contentX, y[0], contentWidth, "Also Show Title", cfg::isPromptTitle, cfg::setPromptTitle, cfg);
        y[0] += 24;
        w.add(new StringWidget(contentX, y[0], contentWidth, 12,
                Component.literal("§7Prompt text (supports § color codes):"), Minecraft.getInstance().font));
        y[0] += 14;
        CommitEditBox text = new CommitEditBox(Minecraft.getInstance().font, contentX, y[0], contentWidth, 18,
                Component.literal("Prompt text"));
        text.setMaxLength(64);
        text.setValue(cfg.getPromptText());
        text.setResponder(v -> {
            cfg.setPromptText(v);
            cfg.save();
        });
        w.add(text);
        text.enterRunsResponder();
        y[0] += 26;

        header(w, contentX, y, contentWidth, "M7 Prompts (also F7)");
        toggle(w, contentX, y[0], contentWidth, "Skip Tank/Healer", cfg::isSkipTankHealer, cfg::setSkipTankHealer, cfg);
        y[0] += 24;
        for (RagAxePrompt prompt : RagAxePrompt.values()) {
            if (prompt != RagAxePrompt.F5_LIVID) {
                promptRows(w, contentX, y, contentWidth, cfg, prompt);
            }
        }
        header(w, contentX, y, contentWidth, "M5 Prompts (also F5)");
        promptRows(w, contentX, y, contentWidth, cfg, RagAxePrompt.F5_LIVID);

        dependents(w, requestRebuild, "M7 Wither King Line", "Sound", "M7 Wither King Line Lead");
        dependents(w, requestRebuild, "M7 Dragon Spawns", "Sound", "M7 Dragon Spawns Lead");
        dependents(w, requestRebuild, "M7 Necron Drop-down", "Sound", "M7 Necron Drop-down Lead");
        dependents(w, requestRebuild, "M7 Storm (P2)", "Sound", "M7 Storm (P2) Lead");
        dependents(w, requestRebuild, "F5/M5 Livid", "Sound", "F5/M5 Livid Lead");
        return w;
    }

    private static void promptRows(List<AbstractWidget> w, int contentX, int[] y, int contentWidth, RagAxeConfig cfg,
                                   RagAxePrompt prompt) {
        int half = (contentWidth - 6) / 2;
        int colB = contentX + half + 6;
        toggle(w, contentX, y[0], half, prompt.label, () -> cfg.isPromptEnabled(prompt),
                v -> cfg.setPromptEnabled(prompt, v), cfg);
        toggle(w, colB, y[0], half, "Sound", () -> cfg.isPromptSound(prompt),
                v -> cfg.setPromptSound(prompt, v), cfg);
        y[0] += 22;
        w.add(new ThemedSliderButton(contentX, y[0], contentWidth, 18, leadLabel(cfg, prompt),
                cfg.getPromptLeadMs(prompt) / (double) RagAxeConfig.MAX_LEAD_MS) {
            @Override
            protected void updateMessage() {
                setMessage(leadLabel(cfg, prompt));
            }

            @Override
            protected void applyValue() {
                cfg.setPromptLeadMs(prompt, (int) (Math.round(this.value * RagAxeConfig.MAX_LEAD_MS / 250.0) * 250));
                saveOnRelease(() -> cfg.save());
            }
        });
        y[0] += 24;
    }

    private static Component leadLabel(RagAxeConfig cfg, RagAxePrompt prompt) {
        return Component.literal(String.format(Locale.US, "%s Lead: §6%dms", prompt.label, cfg.getPromptLeadMs(prompt)));
    }

    private static void header(List<AbstractWidget> w, int x, int[] y, int width, String title) {
        y[0] += 4;
        w.add(SectionHeaders.row(x, y[0], width, title, false));
        y[0] += 14;
    }

    private static void master(List<AbstractWidget> w, int x, int[] y, int width, String label, Supplier<Boolean> get,
                               Consumer<Boolean> set, RagAxeConfig cfg, Runnable requestRebuild) {
        w.add(onOffButton(label, get::get, set, cfg::save, requestRebuild, x, y[0], width, 20));
        y[0] += 24;
    }

    private static void toggle(List<AbstractWidget> w, int x, int y, int width, String label, Supplier<Boolean> get,
                               Consumer<Boolean> set, RagAxeConfig cfg) {
        w.add(SettingsButtonWidget.builder(onOff(label, get.get()), btn -> {
                    boolean now = !get.get();
                    set.accept(now);
                    cfg.save();
                    btn.setMessage(onOff(label, now));
                }).bounds(x, y, width, 18).build());
    }
}
