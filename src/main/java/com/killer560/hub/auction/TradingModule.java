package com.killer560.hub.auction;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AhAdvisorTab;
import com.killer560.hub.gui.tab.AhFlipperTab;
import com.killer560.hub.gui.tab.AhPriceButtonsTab;
import com.killer560.hub.gui.tab.AuctionHouseTab;
import com.killer560.hub.gui.tab.BazaarAdvisorTab;
import com.killer560.hub.gui.tab.BazaarFlipTab;
import com.killer560.hub.gui.tab.BazaarOrderHelperTab;
import com.killer560.hub.gui.tab.BazaarTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auction House, Bazaar, the Bazaar and AH Advisors and Flippers: they open and price through each other. */
public final class TradingModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", AuctionHouseTab::new);
        ctx.card("Items", BazaarTab::new);
        ctx.card("Items", BazaarOrderHelperTab::new);
        ctx.card("Items", BazaarAdvisorTab::new);
        ctx.card("Items", AhAdvisorTab::new);
        ctx.card("Items", AhPriceButtonsTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Items", AhFlipperTab::new);
            ctx.card("Items", BazaarFlipTab::new);
        }
        ctx.config(com.killer560.hub.auction.AuctionConfig::load);
        ctx.config(com.killer560.hub.auction.AuctionHouseConfig::load);
        ctx.config(com.killer560.hub.bazaar.BazaarConfig::load);
        ctx.config(com.killer560.hub.bazaar.BazaarOrderHelperConfig::load);
        ctx.config(com.killer560.hub.bazaarflip.BazaarFlipConfig::load);
        ctx.config(com.killer560.hub.ahflip.AhFlipConfig::load);
        ctx.config(com.killer560.hub.bazaaradvisor.BazaarAdvisorConfig::load);
        com.killer560.hub.auction.AuctionHouseFeature.register();
        com.killer560.hub.bazaar.BazaarFeature.register();
        com.killer560.hub.auction.ListingHelperFeature.register();
        com.killer560.hub.bazaarflip.BazaarFlipFeature.register();
        com.killer560.hub.bazaaradvisor.BazaarAdvisorFeature.register();
        com.killer560.hub.bazaaradvisor.BazaarAdvisorCommands.register();
        com.killer560.hub.bazaarflip.BazaarFlipCommands.register();
        com.killer560.hub.ahflip.AhFlipper.register();
    }
}
