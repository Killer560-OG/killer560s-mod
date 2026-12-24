package com.killer560.hub.lowball;

import com.killer560.hub.gui.tab.LowballAdsTab;
import com.killer560.hub.gui.tab.LowballCalcTab;
import com.killer560.hub.gui.tab.SellerHighlightTab;
import com.killer560.hub.gui.tab.TradeLogTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Lowball Calculator, Trade Log, Lowball Ads and Seller Highlight. */
public final class LowballModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.path("lowball", "skyblock/lowball");
        ctx.card("Items", LowballCalcTab::new);
        ctx.card("Items", TradeLogTab::new);
        ctx.card("Items", LowballAdsTab::new);
        ctx.card("Items", SellerHighlightTab::new);
        ctx.config(LowballConfig::load);
        ctx.searchCommand("lowball", "LowballCalcTab");
        ctx.searchCommand("tradelog", "TradeLogTab");
        ctx.searchCommand("lowballad", "LowballAdsTab");
        ctx.searchAlias("lowballing", "lowball");
        ctx.searchAlias("lowballer", "lowball");
        ctx.searchAlias("price check", "lowball calculator");
        ctx.searchAlias("offer calculator", "lowball calculator");
        ctx.searchAlias("real sales", "lowball calculator");
        ctx.searchAlias("trade history", "trade log");
        ctx.searchAlias("trade profit", "trade log");
        ctx.searchAlias("flip profit", "trade log");
        ctx.searchAlias("advertise", "lowball ads");
        ctx.searchAlias("ad sender", "lowball ads");
        ctx.searchAlias("purse ad", "lowball ads");
        ctx.searchAlias("auto advertise", "lowball ads");
        ctx.searchAlias("auto ad", "lowball ads");
        ctx.searchAlias("new hub", "lowball ads");
        ctx.searchAlias("sellers", "seller highlight");
        ctx.searchAlias("trade chat", "seller highlight");
        ctx.searchAlias("highlight selling", "seller highlight");
        LowballCalc.register();
        TradeLog.register();
        LowballAds.register();
        SellerHighlight.register();
    }
}
