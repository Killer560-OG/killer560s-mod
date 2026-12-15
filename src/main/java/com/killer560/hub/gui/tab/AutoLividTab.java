package com.killer560.hub.gui.tab;

import com.killer560.hub.boss.LividSolverConfig;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Auto Livid (cheat build, was Auto M5 inside the Livid Solver tab): its own card, on F5 and M5; settings in
 *  {@link LividSolverConfig} under their old keys, behavior in {@link com.killer560.hub.boss.AutoM5Feature}. */
public class AutoLividTab extends BaseTab {

    public AutoLividTab() {
        super("Auto Livid");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int x, int y, int w, Runnable rebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        LividSolverConfig cfg = LividSolverConfig.getInstance();
        if (masterClosed(widgets, "Auto Livid", cfg::getAutoM5Raw, cfg::setAutoM5, cfg::save, rebuild, x, y, w)) {
            return widgets;
        }
        y += 26;
        widgets.add(SettingsButtonWidget.cycling(modeText(cfg), (btn, dir) -> {
                    cfg.setM5Mode(SettingsButtonWidget.step(cfg.getM5Mode(), dir));
                    cfg.save();
                    btn.setMessage(modeText(cfg));
                    rebuild.run();
                }).bounds(x, y, w, 18).build());
        y += 24;
        boolean full = cfg.getM5Mode() == LividSolverConfig.M5Mode.FULL_AUTO || isSearchScan();
        if (full) {
            y = fullAutoRows(widgets, cfg, x, y, w, rebuild);
        }
        if (cfg.isM5Aim() || !full || isSearchScan()) {
            widgets.add(onOffButton("Aim At Head", cfg::isM5AimHead, cfg::setM5AimHead, cfg::save, null, x, y, w, 18));
            y += 24;
            int span = LividSolverConfig.MAX_SMOOTHING - LividSolverConfig.MIN_SMOOTHING;
            widgets.add(new ThemedSliderButton(x, y, w, 18, smoothingText(cfg),
                    (cfg.getM5Smoothing() - LividSolverConfig.MIN_SMOOTHING) / (double) span) {
                @Override
                protected void updateMessage() {
                    setMessage(smoothingText(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.setM5Smoothing(LividSolverConfig.MIN_SMOOTHING + (int) Math.round(this.value * span));
                    saveOnRelease(cfg::save);
                }
            }.steps(span));
            y += 24;
        }
        if (full) {
            widgets.add(onOffButton("Auto Kill", cfg::isM5Kill, cfg::setM5Kill, cfg::save, rebuild, x, y, w, 18));
            if (cfg.isM5Kill() || isSearchScan()) {
                y += 24;
                widgets.add(onOffButton("Kill Only As Mage", cfg::isM5MageOnly, cfg::setM5MageOnly, cfg::save, null, x, y, w, 18));
            }
        }
        return widgets;
    }

    /** The Full Auto only rows: the walk, the armor swap, the Ragnarock and the aim switch. */
    private static int fullAutoRows(List<AbstractWidget> widgets, LividSolverConfig cfg, int x, int y, int w, Runnable rebuild) {
        int half = (w - 6) / 2;
        widgets.add(onOffButton("Walk To Mid", cfg::isM5Mid, cfg::setM5Mid, cfg::save, null, x, y, half, 18));
        widgets.add(SettingsButtonWidget.builder(midText(cfg), btn -> {
                    com.killer560.hub.boss.AutoM5Feature.setMidHere();
                    btn.setMessage(midText(cfg));
                }).bounds(x + half + 6, y, w - half - 6, 18).build());
        y += 24;
        widgets.add(onOffButton("Armor Swap", cfg::isM5ArmorSwap, cfg::setM5ArmorSwap, cfg::save, rebuild, x, y, w, 18));
        y += 24;
        if (cfg.isM5ArmorSwap() || isSearchScan()) {
            widgets.add(SettingsButtonWidget.cycling(loadoutText(cfg), (btn, dir) -> {
                        cfg.setM5Loadout(SettingsButtonWidget.step(cfg.getM5Loadout() - 1, dir, LividSolverConfig.MAX_LOADOUT) + 1);
                        cfg.save();
                        btn.setMessage(loadoutText(cfg));
                    }).bounds(x, y, w, 18).build());
            y += 24;
        }
        widgets.add(onOffButton("Ragnarock Buff", cfg::isM5Buff, cfg::setM5Buff, cfg::save, null, x, y, w, 18));
        y += 24;
        widgets.add(onOffButton("Ice Spray", cfg::isM5Spray, cfg::setM5Spray, cfg::save, null, x, y, w, 18));
        y += 24;
        widgets.add(onOffButton("Auto Aim", cfg::isM5Aim, cfg::setM5Aim, cfg::save, rebuild, x, y, w, 18));
        return y + 24;
    }

    private static Component modeText(LividSolverConfig cfg) {
        return Component.literal("Mode: §6" + cfg.getM5Mode().label);
    }

    private static Component midText(LividSolverConfig cfg) {
        net.minecraft.core.BlockPos p = cfg.getM5MidSpot();
        return Component.literal(p == null ? "Set Mid Here: §7not set" : "Set Mid Here: §6" + p.getX() + ", " + p.getY() + ", " + p.getZ());
    }

    private static Component loadoutText(LividSolverConfig cfg) {
        return Component.literal("Loadout: §6" + cfg.getM5Loadout());
    }

    private static Component smoothingText(LividSolverConfig cfg) {
        return Component.literal("Smoothing: " + cfg.getM5Smoothing());
    }
}
