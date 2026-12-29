package com.killer560.hub.gui.tab;

import com.killer560.hub.autodebuff.AutoDebuffConfig;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Auto Debuff (cheat build only), see {@link com.killer560.hub.autodebuff.AutoDebuffFeature}. */
public class AutoDebuffTab extends BaseTab {

    public AutoDebuffTab() {
        super("Auto Debuff");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        AutoDebuffConfig cfg = AutoDebuffConfig.getInstance();
        w.add(onOffButton("Auto Debuff", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, contentY, contentWidth, 20));
        if (!cfg.isEnabled() && !isSearchScan()) {
            return w;
        }
        int half = Math.max(100, (contentWidth - 8) / 2);
        int colB = contentX + half + 8;
        int y = contentY + 24;
        toggle(w, contentX, y, half, "Walk To Dragon", cfg::isWalk, cfg::setWalk, cfg);
        toggle(w, colB, y, half, "Human Mode", cfg::isHuman, cfg::setHuman, cfg);
        y += 22;
        // Per class; Archer and Berserker are absent because they take no part in the debuff.
        toggle(w, contentX, y, half, "On Mage", cfg::isOnMage, cfg::setOnMage, cfg);
        toggle(w, colB, y, half, "Mage Melee After", cfg::isMeleeAfter, cfg::setMeleeAfter, cfg);
        y += 22;
        toggle(w, contentX, y, half, "On Healer", cfg::isOnHealer, cfg::setOnHealer, cfg);
        toggle(w, colB, y, half, "On Tank", cfg::isOnTank, cfg::setOnTank, cfg);
        return w;
    }

    private static void toggle(List<AbstractWidget> w, int x, int y, int width, String label, BooleanSupplier get,
                               Consumer<Boolean> set, AutoDebuffConfig cfg) {
        w.add(SettingsButtonWidget.builder(onOff(label, get.getAsBoolean()), btn -> {
                    boolean now = !get.getAsBoolean();
                    set.accept(now);
                    cfg.save();
                    btn.setMessage(onOff(label, now));
                }).bounds(x, y, width, 18).build());
    }
}
