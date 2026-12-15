package com.killer560.hub.gui.tab;

import com.killer560.hub.ahflip.AhFlipConfig;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** AH Advisor settings - legit: each flip the scan finds goes in chat with a clickable [Open]; you do the buying. The
 *  filters also steer the AH Flipper, so they show whatever the switch says. */
public class AhAdvisorTab extends BaseTab {

    public AhAdvisorTab() {
        super("AH Advisor");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        AhFlipConfig cfg = AhFlipConfig.getInstance();
        w.add(onOffButton("AH Advisor", cfg::isAdvisorEnabledRaw, cfg::setAdvisorEnabled, cfg::save, requestRebuild,
                contentX, contentY, contentWidth, 20));
        int x = contentX;
        int y = contentY + 26;
        int width = contentWidth;
        w.add(cycling(x, y, width, () -> "Min Profit %: §6" + cfg.getMinProfitPercent() + "%",
                cfg::stepMinProfitPercent, cfg));
        y += 22;
        w.add(cycling(x, y, width, () -> String.format(Locale.US, "Undercut: §6%.1f%%",
                cfg.getUndercutTenths() / 10.0), cfg::stepUndercut, cfg));
        y += 22;
        w.add(cycling(x, y, width, () -> "Min Profit: §6" + coins(cfg.getMinProfit(), "Off"), cfg::stepMinProfit, cfg));
        y += 22;
        w.add(cycling(x, y, width, () -> "Min Sell Price: §6" + coins(cfg.getMinSellPrice(), "Off"),
                cfg::stepMinSellPrice, cfg));
        y += 22;
        w.add(cycling(x, y, width, () -> "Max Buy Price: §6" + coins(cfg.getMaxBuyPrice(), "Your purse"),
                cfg::stepMaxBuyPrice, cfg));
        y += 22;
        w.add(cycling(x, y, width, () -> "Min Listings: §6" + cfg.getMinListings(), cfg::stepMinListings, cfg));
        dependents(w, requestRebuild, "AH Advisor", "*");
        return w;
    }

    private static String coins(long v, String zero) {
        return v <= 0 ? zero : DungeonChestValuer.formatCoins(v);
    }

    static AbstractWidget cycling(int x, int y, int width, java.util.function.Supplier<String> label,
                                  java.util.function.IntConsumer step, AhFlipConfig cfg) {
        return SettingsButtonWidget.cycling(Component.literal(label.get()), (btn, dir) -> {
            step.accept(dir);
            cfg.save();
            btn.setMessage(Component.literal(label.get()));
        }).bounds(x, y, width, 18).build();
    }
}
