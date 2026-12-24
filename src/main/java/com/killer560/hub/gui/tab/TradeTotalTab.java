package com.killer560.hub.gui.tab;

import com.killer560.hub.chestvalue.TradeTotal;
import com.killer560.hub.chestvalue.TradeTotalConfig;
import com.killer560.hub.modules.Modules;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Trade Total settings - see {@link TradeTotal}: the switch and the difference line. */
public class TradeTotalTab extends BaseTab {

    public TradeTotalTab() {
        super("Trade Total");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        TradeTotalConfig cfg = TradeTotalConfig.getInstance();
        if (masterClosed(widgets, "Trade Total", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, contentY, contentWidth)) {
            return widgets;
        }
        int y = contentY + 26;
        widgets.add(onOffButton("Difference", cfg::isDifference, cfg::setDifference, cfg::save, null, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Item Values", cfg::isItemValues, cfg::setItemValues, cfg::save, null, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Deal Rating", cfg::isDealRating, cfg::setDealRating, cfg::save, requestRebuild, contentX, y,
                contentWidth, 18));
        y += 22;
        if (cfg.isDealRating() || isSearchScan()) {
            widgets.add(valueSlider(contentX, y, contentWidth, "Lowball At", "%", TradeTotalConfig.MIN_PERCENT,
                    TradeTotalConfig.MAX_PERCENT, 1, 0, cfg::getLowballPercent, v -> cfg.setLowballPercent((int) Math.round(v)),
                    cfg::save));
            y += 22;
            if (Modules.installed("lowball")) {
                widgets.add(onOffButton("Rate By Lowball Value", cfg::isLowballValue, cfg::setLowballValue, cfg::save, null,
                        contentX, y, contentWidth, 18));
                y += 22;
            }
        }
        widgets.add(onOffButton("Partner Info", cfg::isPartnerInfo, cfg::setPartnerInfo, cfg::save, null, contentX, y,
                contentWidth, 18));
        return widgets;
    }
}
