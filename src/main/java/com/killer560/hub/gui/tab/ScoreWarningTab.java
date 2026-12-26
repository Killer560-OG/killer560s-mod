package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.scorecalc.ScoreCalculatorConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Score Warning: the pre-boss warning and the crypt reminder (see {@link com.killer560.hub.scorecalc.ScoreWarnings}). Two independent
 *  switches, the card is ON while either is. Works with Score Calculator off; backed by {@link ScoreCalculatorConfig}. */
public class ScoreWarningTab extends BaseTab {

    public ScoreWarningTab() {
        super("Score Warning");
    }

    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Pre-Boss Warning", "Crypt Reminder");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        ScoreCalculatorConfig cfg = ScoreCalculatorConfig.getInstance();
        int y = contentY;

        w.add(onOffButton("Pre-Boss Warning", cfg::isPreBossWarning, cfg::setPreBossWarning, cfg::save, requestRebuild, contentX, y, contentWidth, 20));
        y += 24;
        if (cfg.isPreBossWarning() || isSearchScan()) {
            // Mage only, and a Permanent title (DO NOT ENTER PORTAL / ENTER THE PORTAL).
            int half = (contentWidth - 6) / 2;
            w.add(onOffButton("Mage Only", cfg::isPreBossMageOnly, cfg::setPreBossMageOnly, cfg::save,
                    null, contentX, y, half, 18));
            w.add(onOffButton("Permanent", cfg::isPreBossPermanent, cfg::setPreBossPermanent, cfg::save,
                    requestRebuild, contentX + half + 6, y, contentWidth - half - 6, 18));
            y += 22;
            if (cfg.isPreBossPermanent() || isSearchScan()) {
                w.add(onOffButton("List Missing Score", cfg::isPreBossListMissing, cfg::setPreBossListMissing, cfg::save,
                        null, contentX, y, contentWidth, 18));
                y += 22;
            }
            w.add(onOffButton("Color Portal", cfg::isPreBossPortalColor, cfg::setPreBossPortalColor, cfg::save,
                    requestRebuild, contentX, y, contentWidth, 18));
            y += 22;
            if (cfg.isPreBossPortalColor() || isSearchScan()) {
                w.add(onOffButton("Hide Portal Particles", cfg::isPreBossHidePortalParticles, cfg::setPreBossHidePortalParticles,
                        cfg::save, null, contentX, y, contentWidth, 18));
                y += 22;
                y = BoxStyleRows.add(w, com.killer560.hub.util.BoxStyles.SCORE_WARNINGS, contentX, y, contentWidth);
            }
        }
        y += 2;

        w.add(new StringWidget(contentX, y, contentWidth, 12, SectionHeaders.header("Crypt Reminder", false),
                Minecraft.getInstance().font));
        y += 16;
        w.add(onOffButton("Crypt Reminder", cfg::isCryptReminder, cfg::setCryptReminder, cfg::save, requestRebuild, contentX, y, contentWidth, 20));
        y += 24;
        if (cfg.isCryptReminder() || isSearchScan()) {
            int span = ScoreCalculatorConfig.MAX_CRYPT_REMINDER_SECONDS - ScoreCalculatorConfig.MIN_CRYPT_REMINDER_SECONDS;
            w.add(new ThemedSliderButton(contentX, y, contentWidth, 18, timeLabel(cfg),
                    (cfg.getCryptReminderSeconds() - ScoreCalculatorConfig.MIN_CRYPT_REMINDER_SECONDS) / (double) span) {
                @Override
                protected void updateMessage() {
                    setMessage(timeLabel(cfg));
                }

                @Override
                protected void applyValue() {
                    int raw = ScoreCalculatorConfig.MIN_CRYPT_REMINDER_SECONDS + (int) Math.round(this.value * span);
                    int step = ScoreCalculatorConfig.CRYPT_REMINDER_STEP;
                    int v = Math.round(raw / (float) step) * step;
                    if (v != cfg.getCryptReminderSeconds()) {
                        cfg.setCryptReminderSeconds(v);
                        saveOnRelease(() -> cfg.save());
                    }
                }
            });
            y += 22;
            w.add(onOffButton("Tell Party", cfg::isCryptReminderParty, cfg::setCryptReminderParty, cfg::save, null, contentX, y, contentWidth, 18));
            y += 22;
        }
        if (cfg.isPreBossWarning() || cfg.isCryptReminder() || isSearchScan()) {
            w.add(onOffButton("Warning Sound", cfg::isScoreWarningSound, cfg::setScoreWarningSound, cfg::save, null, contentX, y, contentWidth, 18));
        }
        dependents(w, requestRebuild, "Crypt Reminder", "Remind At", "Tell Party");
        return w;
    }

    private static Component timeLabel(ScoreCalculatorConfig cfg) {
        int s = cfg.getCryptReminderSeconds();
        return Component.literal("Remind At: " + (s / 60) + ":" + String.format(java.util.Locale.US, "%02d", s % 60));
    }
}
