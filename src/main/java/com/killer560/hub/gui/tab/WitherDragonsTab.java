package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.witherdragons.WitherDragonsConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** M7 Phase 5 dragons (see {@link com.killer560.hub.witherdragons.WitherDragonsFeature}); the relics have their own card,
 *  {@link RelicHelpersTab}. Ships OFF; every change saves immediately. Info/render only. */
public class WitherDragonsTab extends BaseTab {

    public WitherDragonsTab() {
        super("Wither Dragons");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        WitherDragonsConfig cfg = WitherDragonsConfig.getInstance();
        int[] y = {contentY};
        int gap = 8;
        int half = Math.max(100, (contentWidth - gap) / 2);
        int colB = contentX + half + gap;

        header(w, contentX, y, contentWidth, "Wither Dragons");
        master(w, contentX, y, contentWidth, "Wither Dragons", cfg::isEnabled, cfg::setEnabled, cfg, requestRebuild);

        if (cfg.isEnabled() || isSearchScan()) {
            toggle(w, contentX, y[0], half, "Spawn Timers", cfg::isDragonTimer, cfg::setDragonTimer, cfg);
            w.add(SettingsButtonWidget.cycling(cycleLabel("Timer Style", cfg.getTimerStyle().label), (btn, dir) -> {
                        cfg.setTimerStyle(dir > 0 ? cfg.getTimerStyle().next() : cfg.getTimerStyle().previous());
                        cfg.save();
                        btn.setMessage(cycleLabel("Timer Style", cfg.getTimerStyle().label));
                    }).bounds(colB, y[0], half, 18).build());
            y[0] += 22;

            toggle(w, contentX, y[0], half, "Timer Symbol", cfg::isTimerSymbol, cfg::setTimerSymbol, cfg);
            toggle(w, colB, y[0], half, "Dragon Boxes", cfg::isDragonBoxes, cfg::setDragonBoxes, cfg);
            y[0] += 22;
            y[0] = BoxStyleRows.add(w, com.killer560.hub.util.BoxStyles.WITHER_DRAGONS, contentX, y[0], contentWidth);

            toggle(w, contentX, y[0], half, "Target Tracer", cfg::isDragonTracer, cfg::setDragonTracer, cfg);
            toggle(w, colB, y[0], half, "Dragon Health", cfg::isDragonHealth, cfg::setDragonHealth, cfg);
            y[0] += 22;

            toggle(w, contentX, y[0], half, "Dragon Title", cfg::isDragonTitle, cfg::setDragonTitle, cfg);
            w.add(SettingsButtonWidget.cycling(cycleLabel("Title For", cfg.getTitleMode().label), (btn, dir) -> {
                        cfg.setTitleMode(dir > 0 ? cfg.getTitleMode().next() : cfg.getTitleMode().previous());
                        cfg.save();
                        btn.setMessage(cycleLabel("Title For", cfg.getTitleMode().label));
                    }).bounds(colB, y[0], half, 18).build());
            y[0] += 22;

            toggle(w, contentX, y[0], half, "Title Sound", cfg::isTitleSound, cfg::setTitleSound, cfg);
            w.add(SettingsButtonWidget.cycling(cycleLabel("Dragon Names", cfg.getNameStyle().label), (btn, dir) -> {
                        cfg.setNameStyle(dir > 0 ? cfg.getNameStyle().next() : cfg.getNameStyle().previous());
                        cfg.save();
                        btn.setMessage(cycleLabel("Dragon Names", cfg.getNameStyle().label));
                    }).bounds(colB, y[0], half, 18).build());
            y[0] += 26;

            header(w, contentX, y, contentWidth, "Dragon Alerts");
            toggle(w, contentX, y[0], half, "Send Dragon Spawned", cfg::isSendSpawned, cfg::setSendSpawned, cfg);
            toggle(w, colB, y[0], half, "Send Time Alive", cfg::isSendTime, cfg::setSendTime, cfg);
            y[0] += 22;
            toggle(w, contentX, y[0], half, "Send Ice Sprayed", cfg::isSendSpray, cfg::setSendSpray, cfg);
            toggle(w, colB, y[0], half, "Send Arrows Hit", cfg::isSendArrows, cfg::setSendArrows, cfg);
            y[0] += 22;
            toggle(w, contentX, y[0], half, "Send Dragon Counts", cfg::isSendConfirmation, cfg::setSendConfirmation, cfg);
            y[0] += 26;

            header(w, contentX, y, contentWidth, "Dragon Priority");
            toggle(w, contentX, y[0], half, "Dragon Priority", cfg::isDragonPriority, cfg::setDragonPriority, cfg);
            toggle(w, colB, y[0], half, "First Dragon Only", cfg::isFirstDragonOnly, cfg::setFirstDragonOnly, cfg);
            y[0] += 22;

            w.add(SettingsButtonWidget.cycling(cycleLabel("Solo Priority", cfg.getSoloDebuff().label), (btn, dir) -> {
                        cfg.setSoloDebuff(dir > 0 ? cfg.getSoloDebuff().next() : cfg.getSoloDebuff().previous());
                        cfg.save();
                        btn.setMessage(cycleLabel("Solo Priority", cfg.getSoloDebuff().label));
                    }).bounds(contentX, y[0], half, 18).build());

            y[0] += 24;
        }

        y[0] = hudTextRows(w, "wither_dragon_timers", "Dragon Timers ", true, contentX, contentWidth);

        dependents(w, requestRebuild, "Spawn Timers", cfg.isDragonTimer(), "Timer Style", "Timer Symbol");
        dependents(w, requestRebuild, "Dragon Title", cfg.isDragonTitle(), "Title For", "Title Sound");
        dependents(w, requestRebuild, "Dragon Priority", cfg.isDragonPriority(), "First Dragon Only", "Solo Priority");
        return w;
    }

    private static void header(List<AbstractWidget> w, int x, int[] y, int width, String title) {
        y[0] += 4;
        w.add(SectionHeaders.row(x, y[0], width, title, false));
        y[0] += 14;
    }

    private static void master(List<AbstractWidget> w, int x, int[] y, int width, String label, Supplier<Boolean> get,
                               Consumer<Boolean> set, WitherDragonsConfig cfg, Runnable requestRebuild) {
        w.add(onOffButton(label, get::get, set, cfg::save, requestRebuild, x, y[0], width, 20));
        y[0] += 24;
    }

    private static void toggle(List<AbstractWidget> w, int x, int y, int width, String label, Supplier<Boolean> get,
                               Consumer<Boolean> set, WitherDragonsConfig cfg) {
        w.add(SettingsButtonWidget.builder(onOff(label, get.get()), btn -> {
                    boolean now = !get.get();
                    set.accept(now);
                    cfg.save();
                    btn.setMessage(onOff(label, now));
                }).bounds(x, y, width, 18).build());
    }

    private static Component cycleLabel(String label, String value) {
        return Component.literal(label + ": §6" + value);
    }
}
