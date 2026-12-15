package com.killer560.hub.gui.tab;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.witherdragons.RelicHelpersConfig;
import com.killer560.hub.witherdragons.WitherDragonsConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** The M7 Phase 5 relics card: King Relics (legit, saved in the Wither Dragons file) and the cheat build's Relic Triggerbot
 *  and Relic Look under the red header. Three features side by side, each with its own switch ({@link #masterToggles}).
 *  The class keeps its old name: it is the card id saved binds use. */
public class RelicHelpersTab extends BaseTab {

    private static final int ROW = 18;
    private static final int GAP = 6;

    public RelicHelpersTab() {
        super("Relics");
    }

    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "King Relics", "Relic Triggerbot", "Relic Look");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        WitherDragonsConfig dc = WitherDragonsConfig.getInstance();
        int[] y = {contentY};
        int halfW = (contentWidth - GAP) / 2;
        int rightX = contentX + halfW + GAP;
        int rightW = Math.max(1, contentWidth - halfW - GAP);

        w.add(onOffButton("King Relics", dc::isRelicsEnabled, dc::setRelicsEnabled, dc::save, requestRebuild, contentX, y[0], contentWidth, 20));
        y[0] += 24;
        if (dc.isRelicsEnabled() || isSearchScan()) {
            w.add(toggle("Relic Spawn Timer", dc::isRelicSpawnTimer, dc::setRelicSpawnTimer, dc::save, contentX, y[0], halfW));
            w.add(new ThemedSliderButton(rightX, y[0], rightW, ROW, relicTicksLabel(dc), dc.getRelicSpawnTicks() / 100.0) {
                @Override
                protected void updateMessage() {
                    setMessage(relicTicksLabel(dc));
                }

                @Override
                protected void applyValue() {
                    dc.setRelicSpawnTicks((int) Math.round(this.value * 100));
                    saveOnRelease(dc::save);
                }
            });
            y[0] += ROW + GAP;
            w.add(toggle("Highlight Cauldron", dc::isRelicHighlight, dc::setRelicHighlight, dc::save, contentX, y[0], halfW));
            w.add(toggle("Cauldron Tracer", dc::isRelicTracer, dc::setRelicTracer, dc::save, rightX, y[0], rightW));
            y[0] += ROW + GAP;
            y[0] = BoxStyleRows.add(w, com.killer560.hub.util.BoxStyles.KING_RELICS, contentX, y[0], contentWidth);
            w.add(toggle("Send Place Time", dc::isRelicPlaceTime, dc::setRelicPlaceTime, dc::save, contentX, y[0], halfW));
            w.add(toggle("Party Relic Summary", dc::isRelicSummary, dc::setRelicSummary, dc::save, rightX, y[0], rightW));
            y[0] += ROW + GAP;
            // Only drops his own click on another relic's cauldron (nothing is sent), so legit.
            w.add(toggle("Block Wrong Relic", dc::isBlockWrongRelic, dc::setBlockWrongRelic, dc::save, contentX, y[0], halfW));
            y[0] += ROW + GAP;
        }
        y[0] = hudTextRows(w, "king_relic_timer", "King Relic Timer ", true, contentX, contentWidth);

        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return w;
        }
        RelicHelpersConfig cfg = RelicHelpersConfig.getInstance();
        y[0] += 4;
        w.add(SectionHeaders.row(contentX, y[0], contentWidth, "Relic Triggerbot", true));
        y[0] += 16;
        w.add(onOffButton("Relic Triggerbot", cfg::isTriggerEnabledRaw, cfg::setTriggerEnabled, cfg::save, requestRebuild, contentX, y[0], contentWidth, 20));
        y[0] += 24;
        if (cfg.isTriggerEnabledRaw() || isSearchScan()) {
            w.add(toggle("Pick Up Relics", cfg::isTriggerPickup, cfg::setTriggerPickup, cfg::save, contentX, y[0], halfW));
            w.add(toggle("Place Relics", cfg::isTriggerPlace, cfg::setTriggerPlace, cfg::save, rightX, y[0], rightW));
            y[0] += ROW + GAP;
            w.add(toggle("Swap To Relic", cfg::isSwapToRelic, cfg::setSwapToRelic, cfg::save, contentX, y[0], halfW));
            w.add(SettingsButtonWidget.cycling(cooldownText(cfg), (btn, dir) -> {
                cfg.setCooldownMs((int) SettingsButtonWidget.step(cfg.getCooldownMs(), 50, 0, RelicHelpersConfig.MAX_COOLDOWN_MS, dir));
                cfg.save();
                btn.setMessage(cooldownText(cfg));
            }).bounds(rightX, y[0], rightW, ROW).build());
            y[0] += ROW + GAP;
        }

        y[0] += 4;
        w.add(SectionHeaders.row(contentX, y[0], contentWidth, "Relic Look", true));
        y[0] += 16;
        w.add(onOffButton("Relic Look", cfg::isLookEnabledRaw, cfg::setLookEnabled, cfg::save, requestRebuild, contentX, y[0], contentWidth, 20));
        y[0] += 24;
        if (cfg.isLookEnabledRaw() || isSearchScan()) {
            w.add(toggle("Look At Relic", cfg::isLookAtRelic, cfg::setLookAtRelic, cfg::save, contentX, y[0], halfW));
            w.add(toggle("Look At Cauldron", cfg::isLookAtCauldron, cfg::setLookAtCauldron, cfg::save, rightX, y[0], rightW));
            y[0] += ROW + GAP;
            w.add(SettingsButtonWidget.cycling(rangeText(cfg), (btn, dir) -> {
                cfg.setLookRange((int) SettingsButtonWidget.step(cfg.getLookRange(), 1, RelicHelpersConfig.MIN_LOOK_RANGE,
                        RelicHelpersConfig.MAX_LOOK_RANGE, dir));
                cfg.save();
                btn.setMessage(rangeText(cfg));
            }).bounds(contentX, y[0], halfW, ROW).build());
            y[0] += ROW + GAP;
        }
        dependents(w, requestRebuild, "Relic Spawn Timer", "Relic Spawn Ticks");
        dependents(w, requestRebuild, "Relic Triggerbot", "Pick Up Relics", "Place Relics", "Swap To Relic", "Cooldown");
        dependents(w, requestRebuild, "Relic Look", "Look At Relic", "Look At Cauldron", "Look Range");
        return w;
    }

    private static SettingsButtonWidget toggle(String label, BooleanSupplier get, Consumer<Boolean> set, Runnable save,
                                               int x, int y, int width) {
        return onOffButton(label, get, set, save, null, x, y, width, ROW);
    }

    private static Component relicTicksLabel(WitherDragonsConfig cfg) {
        return Component.literal("Relic Spawn Ticks: §6" + cfg.getRelicSpawnTicks());
    }

    private static Component cooldownText(RelicHelpersConfig cfg) {
        return Component.literal("Cooldown: " + cfg.getCooldownMs() + " ms");
    }

    private static Component rangeText(RelicHelpersConfig cfg) {
        return Component.literal("Look Range: " + cfg.getLookRange() + " blocks");
    }
}
