package com.killer560.hub.lowball;

import com.killer560.hub.gui.tab.LowballCalcTab;
import com.killer560.hub.gui.tab.TradeLogTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Lowball Calculator and Trade Log. */
public final class LowballModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.path("lowball", "skyblock/lowball");
        ctx.card("Items", LowballCalcTab::new);
        ctx.card("Items", TradeLogTab::new);
        ctx.config(LowballConfig::load);
        ctx.searchCommand("lowball", "LowballCalcTab");
        ctx.searchCommand("tradelog", "TradeLogTab");
        ctx.searchAlias("lowballing", "lowball");
        ctx.searchAlias("lowballer", "lowball");
        ctx.searchAlias("price check", "lowball calculator");
        ctx.searchAlias("offer calculator", "lowball calculator");
        ctx.searchAlias("trade history", "trade log");
        ctx.searchAlias("trade profit", "trade log");
        ctx.searchAlias("flip profit", "trade log");
        LowballCalc.register();
        TradeLog.register();
    }
}
