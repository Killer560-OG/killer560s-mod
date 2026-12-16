package com.killer560.hub.gui.tab;

import com.killer560.hub.lowball.LowballConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Trade Log settings - see {@link com.killer560.hub.lowball.TradeLog}: the switch and the chat summary. */
public class TradeLogTab extends BaseTab {

    public TradeLogTab() {
        super("Trade Log");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        LowballConfig cfg = LowballConfig.getInstance();
        if (masterClosed(widgets, "Trade Log", cfg::isTradeLog, cfg::setTradeLog, cfg::save, requestRebuild,
                contentX, contentY, contentWidth)) {
            return widgets;
        }
        widgets.add(onOffButton("Chat Summary", cfg::isTradeSummary, cfg::setTradeSummary, cfg::save, null, contentX,
                contentY + 26, contentWidth, 18));
        return widgets;
    }
}
