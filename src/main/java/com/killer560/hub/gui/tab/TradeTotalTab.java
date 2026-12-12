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
        return widgets;
    }
}
