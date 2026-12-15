package com.killer560.hub.gui.tab;

import com.killer560.hub.arrowalign.ArrowAlignConfig;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Auto Arrow Align - the cheat half of Arrow Align (Trigger Bot and Aura with their P3-only, crouch, clicks per tick,
 *  same-tick turn, Leave Last Arrow and cooldown/range settings), split out of {@link ArrowAlignTab} on 2026-12-02
 *  (killer560: "split that just like I4 into a legit and a cheat setting"). Cheat build only; same config file and
 *  keys as before the split, and each switch works without the Arrow Align solver being on. */
public class AutoArrowAlignTab extends BaseTab {

    public AutoArrowAlignTab() {
        super("Auto Arrow Align");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    /** Trigger Bot and Aura are independent features: the card is ON while either is, OFF only when both are. */
    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Trigger Bot", "Aura");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return widgets;
        }
        int y = contentY;
        ArrowAlignConfig cfg = ArrowAlignConfig.getInstance();

        // One block per mode: header, its switch, its settings.
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Trigger Bot", true));
        y += 16;
        widgets.add(onOffButton("Trigger Bot", cfg::getTriggerBotRaw, cfg::setTriggerBotEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;

        if (cfg.getTriggerBotRaw() || isSearchScan()) {
            widgets.add(onOffButton("Trigger Bot Only During P3", cfg::isTriggerBotOnlyP3, cfg::setTriggerBotOnlyP3, cfg::save,
                    null, contentX, y, contentWidth, 18));
            y += 22;
            widgets.add(msRange(contentX, y, contentWidth, "Trigger Bot Delay", cfg.getTriggerBotDelayMin(),
                    cfg.getTriggerBotDelayMax(), cfg::setTriggerBotDelayRange, cfg::save));
            y += 22;
            widgets.add(clicksPerTickRow(contentX, y, contentWidth, "Trigger Bot Clicks Per Tick",
                    cfg::getTriggerBotClicksPerTick, cfg::setTriggerBotClicksPerTick, cfg));
            y += 22;
            widgets.add(onOffButton("Leave Last Arrow", cfg::isTriggerBotLeaveLastArrow, cfg::setTriggerBotLeaveLastArrow,
                    cfg::save, null, contentX, y, contentWidth, 18));
            y += 22;
            widgets.add(onOffButton("Disable Trigger Bot While Crouching", cfg::isTriggerBotDisableWhileCrouching,
                    cfg::setTriggerBotDisableWhileCrouching, cfg::save, null, contentX, y, contentWidth, 18));
            y += 22;
        }

        y += 6;
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Aura", true));
        y += 16;
        widgets.add(onOffButton("Aura", cfg::getAuraRaw, cfg::setAuraEnabled, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;

        if (cfg.getAuraRaw() || isSearchScan()) {
            widgets.add(onOffButton("Aura Only During P3", cfg::isAuraOnlyP3, cfg::setAuraOnlyP3, cfg::save,
                    null, contentX, y, contentWidth, 18));
            y += 22;
            widgets.add(onOffButton("Disable Aura While Crouching", cfg::isAuraDisableWhileCrouching,
                    cfg::setAuraDisableWhileCrouching, cfg::save, null, contentX, y, contentWidth, 18));
            y += 22;
            widgets.add(clicksPerTickRow(contentX, y, contentWidth, "Aura Clicks Per Tick", cfg::getAuraClicksPerTick,
                    cfg::setAuraClicksPerTick, cfg));
            y += 22;
            widgets.add(onOffButton("Turn And Click Same Tick", cfg::isAuraSameTickTurn, cfg::setAuraSameTickTurn,
                    cfg::save, null, contentX, y, contentWidth, 18));
            y += 22;
            widgets.add(onOffButton("Leave Last Arrow", cfg::isAuraLeaveLastArrow, cfg::setAuraLeaveLastArrow,
                    cfg::save, null, contentX, y, contentWidth, 18));
            y += 22;
            widgets.add(msSlider(contentX, y, contentWidth, "Aura Cooldown", cfg::getAuraCooldownMs,
                    cfg::setAuraCooldownMs, cfg::save));
            y += 22;

            double minRange = ArrowAlignConfig.MIN_AURA_RANGE;
            double maxRange = ArrowAlignConfig.MAX_AURA_RANGE;
            widgets.add(new ThemedSliderButton(contentX, y, contentWidth, 18, rangeText(cfg),
                    (cfg.getAuraRange() - minRange) / (maxRange - minRange)) {
                @Override
                protected void updateMessage() {
                    setMessage(rangeText(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.setAuraRange(minRange + this.value * (maxRange - minRange));
                    saveOnRelease(() -> cfg.save());
                }
            });
        }
        dependents(widgets, requestRebuild, "Trigger Bot", "Trigger Bot Only During P3", "Trigger Bot Delay",
                "Trigger Bot Clicks Per Tick", "Leave Last Arrow", "Disable Trigger Bot While Crouching");
        dependents(widgets, requestRebuild, "Aura", "Aura Only During P3", "Disable Aura While Crouching",
                "Aura Clicks Per Tick", "Turn And Click Same Tick", "Leave Last Arrow", "Aura Cooldown", "Aura Range");
        return widgets;
    }

    private static AbstractWidget clicksPerTickRow(int x, int y, int width, String label,
            java.util.function.IntSupplier get, java.util.function.IntConsumer set, ArrowAlignConfig cfg) {
        return SettingsButtonWidget.cycling(Component.literal(label + ": " + get.getAsInt()), (btn, dir) -> {
            set.accept((int) SettingsButtonWidget.step(get.getAsInt(), 1, 1, ArrowAlignConfig.MAX_AURA_CLICKS_PER_TICK, dir));
            cfg.save();
            btn.setMessage(Component.literal(label + ": " + get.getAsInt()));
        }).bounds(x, y, width, 18).build();
    }

    private static Component rangeText(ArrowAlignConfig cfg) {
        return Component.literal(String.format(Locale.US, "Aura Range: %.1f", cfg.getAuraRange()));
    }
}
