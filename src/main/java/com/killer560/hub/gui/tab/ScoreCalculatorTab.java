package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.scorecalc.ScoreCalculator;
import com.killer560.hub.scorecalc.ScoreCalculatorConfig;
import com.killer560.hub.scorecalc.ScoreCalculatorFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Dungeon Score Calculator settings, see {@link ScoreCalculatorFeature} / {@link ScoreCalculator}. Also the Score HUD's tab: the Bonus
 *  Kill Alerts and the 270/300 "Send Now" buttons live here ({@link ScoreCalculatorConfig}). */
public class ScoreCalculatorTab extends BaseTab {

    public ScoreCalculatorTab() {
        super("Score Calculator");
    }

    /** The card reads ON while the calculator or any 270/300 alert is on: the alerts run without the calculator. */
    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Score Calculator", "270 Title", "300 Title", "270 Party Message", "300 Party Message");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        ScoreCalculatorConfig cfg = ScoreCalculatorConfig.getInstance();
        int gap = 4;
        int colW = (contentWidth - gap) / 2;
        int col2X = contentX + colW + gap;
        int y = contentY;

        widgets.add(onOffButton("Score Calculator", cfg::isEnabled, cfg::setEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 20));
        y += 24;

        if (!cfg.isEnabled() && !isSearchScan()) {
            // The 270/300 title popups and party messages work without the calculator; only the chat note needs it.
            scoreAlerts(widgets, cfg, contentX, y, contentWidth);
            alertDependents(widgets, requestRebuild);
            return widgets;
        }

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "HUD", false));
        y += 16;
        widgets.add(toggle("Show Breakdown", cfg.isShowBreakdown(), v -> cfg.setShowBreakdown(v), cfg, contentX, y, colW));
        widgets.add(toggle("Secrets Needed", cfg.isShowSecretsNeeded(), v -> cfg.setShowSecretsNeeded(v), cfg, col2X, y, colW));
        y += 22;
        widgets.add(toggle("Crypts", cfg.isShowCrypts(), v -> cfg.setShowCrypts(v), cfg, contentX, y, colW));
        widgets.add(toggle("Deaths", cfg.isShowDeaths(), v -> cfg.setShowDeaths(v), cfg, col2X, y, colW));
        y += 22;
        widgets.add(toggle("Bonus Kills", cfg.isShowMimicPrince(), v -> cfg.setShowMimicPrince(v), cfg, contentX, y, colW));
        widgets.add(toggle("Score Text Shadow", cfg.isTextShadow(), v -> cfg.setTextShadow(v), cfg, col2X, y, colW));
        y += 22;
        widgets.add(colorButton("Label Color", cfg::getLabelColor, cfg::setLabelColor, ModChat.ORANGE, cfg, contentX, y, colW));
        widgets.add(colorButton("Sub-label Color", cfg::getSubLabelColor, cfg::setSubLabelColor, ModChat.LIGHT_ORANGE, cfg, col2X, y, colW));
        y += 22;
        widgets.add(colorButton("Value Color", cfg::getValueColor, cfg::setValueColor, ModChat.TEXT, cfg, contentX, y, colW));
        widgets.add(colorButton("Good Color", cfg::getGoodColor, cfg::setGoodColor, ModChat.GOOD, cfg, col2X, y, colW));
        y += 22;
        widgets.add(colorButton("Bad Color", cfg::getBadColor, cfg::setBadColor, ModChat.BAD, cfg, contentX, y, colW));
        y += 28;

        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Formula", false));
        y += 16;
        widgets.add(SettingsButtonWidget.cycling(paulLabel(cfg), (btn, dir) -> {
                    cfg.setPaulMode(dir > 0 ? cfg.getPaulMode().next() : cfg.getPaulMode().previous());
                    cfg.save();
                    btn.setMessage(paulLabel(cfg));
                }).bounds(contentX, y, colW, 18).build());
        widgets.add(toggle("Assume Spirit Pet", cfg.isAssumeSpiritPet(), v -> cfg.setAssumeSpiritPet(v), cfg, col2X, y, colW));
        y += 22;
        widgets.add(toggle("Count Blaze And Tic Tac Toe From Chat", cfg.isChatPuzzleDone(), v -> cfg.setChatPuzzleDone(v), cfg, contentX, y, contentWidth));
        y += 28;

        // ---- Bonus Kill Alerts ----
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Bonus Kill Alerts", false));
        y += 16;
        y = alertRow(widgets, "Mimic Killed Msg",
                contentX, y, contentWidth, cfg.isMimicAlertEnabled(), cfg::setMimicAlertEnabled,
                cfg.getMimicAlertMessage(), cfg::setMimicAlertMessage);
        y = alertRow(widgets, "Prince Killed Msg",
                contentX, y, contentWidth, cfg.isPrinceAlertEnabled(), cfg::setPrinceAlertEnabled,
                cfg.getPrinceAlertMessage(), cfg::setPrinceAlertMessage);
        y = alertRow(widgets, "Bat Killed Msg",
                contentX, y, contentWidth, cfg.isBatAlertEnabled(), cfg::setBatAlertEnabled,
                cfg.getBatAlertMessage(), cfg::setBatAlertMessage);
        y += 6;

        y = scoreAlerts(widgets, cfg, contentX, y, contentWidth);
        widgets.add(toggle("Score Chat Note", cfg.isChatNote(), v -> cfg.setChatNote(v), cfg, contentX, y, colW));
        widgets.add(toggle("Alert Sound", cfg.isAlertSound(), v -> cfg.setAlertSound(v), cfg, col2X, y, colW));

        dependents(widgets, requestRebuild, "Mimic Killed Msg", "Mimic Killed Msg Message");
        dependents(widgets, requestRebuild, "Prince Killed Msg", "Prince Killed Msg Message");
        dependents(widgets, requestRebuild, "Bat Killed Msg", "Bat Killed Msg Message");
        alertDependents(widgets, requestRebuild);
        return widgets;
    }

    private static void alertDependents(List<AbstractWidget> widgets, Runnable rebuild) {
        for (String score : new String[]{"270", "300"}) {
            dependents(widgets, rebuild, score + " Title", score + " Title Text");
            dependents(widgets, rebuild, score + " Party Message", "Send " + score + " Now", score + " Party Message");
        }
    }

    /** The 270 and 300 sections (title, party message, their texts); returns the number to add to the y after them. */
    private static int scoreAlerts(List<AbstractWidget> widgets, ScoreCalculatorConfig cfg, int x, int y, int w) {
        int colW = (w - 4) / 2;
        for (boolean hi : new boolean[] {false, true}) {
            int n = hi ? 300 : 270;
            widgets.add(SectionHeaders.row(x, y, w, n + " Score Alert", false));
            y += 16;
            widgets.add(toggle(n + " Title", hi ? cfg.isTitle300() : cfg.isTitle270(), hi ? cfg::setTitle300 : cfg::setTitle270, cfg, x, y, colW));
            y += 20;
            y = textBox(widgets, n + " Title Text", hi ? cfg.getTitle300Text() : cfg.getTitle270Text(),
                    hi ? cfg::setTitle300Text : cfg::setTitle270Text, cfg, x, y, w);
            widgets.add(toggle(n + " Party Message", hi ? cfg.isParty300() : cfg.isParty270(), hi ? cfg::setParty300 : cfg::setParty270, cfg, x, y, colW));
            widgets.add(SettingsButtonWidget.builder(Component.literal("Send " + n + " Now"),
                    btn -> { if (hi) ScoreCalculatorFeature.sendParty300Now(); else ScoreCalculatorFeature.sendParty270Now(); })
                    .bounds(x + colW + 4, y, colW, 18).build());
            y += 20;
            y = textBox(widgets, n + " Party Message", hi ? cfg.getParty300Message() : cfg.getParty270Message(),
                    hi ? cfg::setParty300Message : cfg::setParty270Message, cfg, x, y, w);
            y += 6;
        }
        return y;
    }

    private static SettingsButtonWidget colorButton(String label, java.util.function.IntSupplier get,
                                                    java.util.function.IntConsumer set, int defaultRgb,
                                                    ScoreCalculatorConfig cfg, int x, int y, int w) {
        return SettingsButtonWidget.builder(ColorSwatch.label(label, get.getAsInt()), btn -> {
            Minecraft client = Minecraft.getInstance();
            McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), label,
                    0xFF000000 | get.getAsInt(), 0xFF000000 | defaultRgb, argb -> {
                set.accept(argb & 0xFFFFFF);
                cfg.save();
            }));
        }).bounds(x, y, w, 18).build();
    }

    private static SettingsButtonWidget toggle(String label, boolean initial, Consumer<Boolean> setter,
                                               ScoreCalculatorConfig cfg, int x, int y, int w) {
        boolean[] state = {initial};
        return SettingsButtonWidget.builder(onOff(label, state[0]), btn -> {
            state[0] = !state[0];
            setter.accept(state[0]);
            cfg.save();
            btn.setMessage(onOff(label, state[0]));
        }).bounds(x, y, w, 18).build();
    }

    private static int textBox(List<AbstractWidget> widgets, String label, String value, Consumer<String> setter,
                               ScoreCalculatorConfig cfg, int x, int y, int w) {
        y = boxLabelAbove(widgets, label, x, y, w);
        CommitEditBox box = new CommitEditBox(Minecraft.getInstance().font, x, y, w, 18, Component.literal(label));
        box.setMaxLength(200);
        box.setValue(value);
        box.setResponder(text -> {
            setter.accept(text);
            cfg.save();
        });
        widgets.add(box);
        box.enterRunsResponder();
        return y + 22;
    }

    /** A bonus-kill alert row: toggle, trigger description and its message text box. */
    private static int alertRow(List<AbstractWidget> widgets, String label, int contentX, int y, int contentWidth,
                                 boolean enabled, Consumer<Boolean> enabledSetter, String message, Consumer<String> messageSetter) {
        ScoreCalculatorConfig cfg = ScoreCalculatorConfig.getInstance();
        boolean[] state = {enabled};
        widgets.add(SettingsButtonWidget.builder(onOff(label, state[0]), btn -> {
                    state[0] = !state[0];
                    enabledSetter.accept(state[0]);
                    cfg.save();
                    btn.setMessage(onOff(label, state[0]));
                }).bounds(contentX, y, 160, 18).build());

        y += 20;

        return textBox(widgets, label + " Message", message, messageSetter, cfg, contentX, y, contentWidth);
    }

    private static Component paulLabel(ScoreCalculatorConfig cfg) {
        return Component.literal("Paul (EZPZ): §6" + cfg.getPaulMode().label);
    }
}
