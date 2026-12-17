package com.killer560.hub.gui.tab;

import com.killer560.hub.chestvalue.TradeTotal;
import com.killer560.hub.chestvalue.TradeTotalConfig;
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
        widgets.add(onOffButton("Difference", cfg::isDifference, cfg::setDifference, cfg::save, null, contentX,
                contentY + 26, contentWidth, 18));
        widgets.add(onOffButton("Item Values", cfg::isItemValues, cfg::setItemValues, cfg::save, null, contentX,
                contentY + 48, contentWidth, 18));
        widgets.add(onOffButton("Deal Rating", cfg::isDealRating, cfg::setDealRating, cfg::save, requestRebuild, contentX,
                contentY + 70, contentWidth, 18));
        if (cfg.isDealRating() || isSearchScan()) {
            widgets.add(valueSlider(contentX, contentY + 92, contentWidth, "Lowball At", "%", TradeTotalConfig.MIN_PERCENT,
                    TradeTotalConfig.MAX_PERCENT, 1, 0, cfg::getLowballPercent, v -> cfg.setLowballPercent((int) Math.round(v)),
                    cfg::save));
        }
        boolean slider = cfg.isDealRating() || isSearchScan();
        widgets.add(onOffButton("Partner Info", cfg::isPartnerInfo, cfg::setPartnerInfo, cfg::save, null, contentX,
                contentY + (slider ? 114 : 92), contentWidth, 18));
        return widgets;
    }
}
