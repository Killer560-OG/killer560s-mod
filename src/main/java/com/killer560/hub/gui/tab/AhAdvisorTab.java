package com.killer560.hub.gui.tab;

import com.killer560.hub.ahflip.AhFlipConfig;
import com.killer560.hub.croesus.DungeonChestValuer;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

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
        w.add(valueSlider(x, y, width, "Min Profit %", "%", 1, AhFlipConfig.MAX_PROFIT_PERCENT, 1, 0,
                cfg::getMinProfitPercent, v -> cfg.setMinProfitPercent((int) Math.round(v)), cfg::save));
        y += 22;
        w.add(valueSlider(x, y, width, "Undercut", "%", 0, AhFlipConfig.MAX_UNDERCUT_TENTHS / 10.0, 0.1, 1,
                () -> cfg.getUndercutTenths() / 10.0, v -> cfg.setUndercutTenths((int) Math.round(v * 10)), cfg::save));
        y += 22;
        w.add(coins(x, y, width, "Min Profit", "Off", false, cfg::getMinProfit, cfg::setMinProfit, cfg));
        y += 22;
        w.add(coins(x, y, width, "Min Sell Price", "Off", false, cfg::getMinSellPrice, cfg::setMinSellPrice, cfg));
        y += 22;
        w.add(coins(x, y, width, "Max Buy Price", "Your purse", true, cfg::getMaxBuyPrice, cfg::setMaxBuyPrice, cfg));
        y += 22;
        w.add(valueSlider(x, y, width, "Min Listings", "", 1, AhFlipConfig.MAX_MIN_LISTINGS, 1, 0,
                cfg::getMinListings, v -> cfg.setMinListings((int) Math.round(v)), cfg::save));
        dependents(w, requestRebuild, "AH Advisor", "*");
        return w;
    }

    /** A coin slider over AhFlipConfig.COIN_STEPS. The saved 0 reads {@code zero}: the left end, or with
     *  {@code zeroLast} (no cap) the right end, past the largest amount. */
    private static AbstractWidget coins(int x, int y, int w, String label, String zero, boolean zeroLast, LongSupplier get,
            LongConsumer set, AhFlipConfig cfg) {
        long[] stops = AhFlipConfig.COIN_STEPS;
        int last = stops.length - 1;
        long v = get.getAsLong();
        int at = AhFlipConfig.stopIndex(stops, v);
        return stopSlider(x, y, w,
                () -> label + ": " + (get.getAsLong() <= 0 ? zero : DungeonChestValuer.formatCoins(get.getAsLong())),
                stops.length, zeroLast ? (v <= 0 ? last : at - 1) : at,
                i -> set.accept(zeroLast ? (i >= last ? 0L : stops[i + 1]) : stops[i]), cfg::save);
    }
}
