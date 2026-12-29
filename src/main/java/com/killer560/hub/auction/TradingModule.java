package com.killer560.hub.auction;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AhPriceButtonsTab;
import com.killer560.hub.gui.tab.AuctionHouseTab;
import com.killer560.hub.gui.tab.BazaarOrderHelperTab;
import com.killer560.hub.gui.tab.BazaarTab;
import com.killer560.hub.gui.tab.FlipperTab;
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
        ctx.card("Items", FlipperTab::new);
        ctx.card("Items", AhPriceButtonsTab::new);
        // The four cards the Flipper card took in keep their toggle keys under their old ids.
        ctx.keybindExtra("BazaarAdvisorTab", "Bazaar Advisor", "Bazaar Advisor Toggle Keybind",
                () -> com.killer560.hub.bazaaradvisor.BazaarAdvisorConfig.getInstance().isEnabledRaw(),
                on -> com.killer560.hub.bazaaradvisor.BazaarAdvisorConfig.getInstance().setEnabled(on),
                () -> com.killer560.hub.bazaaradvisor.BazaarAdvisorConfig.getInstance().save());
        ctx.keybindExtra("AhAdvisorTab", "AH Advisor", "AH Advisor Toggle Keybind",
                () -> com.killer560.hub.ahflip.AhFlipConfig.getInstance().isAdvisorEnabledRaw(),
                on -> com.killer560.hub.ahflip.AhFlipConfig.getInstance().setAdvisorEnabled(on),
                () -> com.killer560.hub.ahflip.AhFlipConfig.getInstance().save());
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.keybindExtra("BazaarFlipTab", "Bazaar Flipper", "Bazaar Flipper Toggle Keybind",
                    () -> com.killer560.hub.bazaarflip.BazaarFlipConfig.getInstance().isEnabledRaw(),
                    on -> com.killer560.hub.bazaarflip.BazaarFlipConfig.getInstance().setEnabled(on),
                    () -> com.killer560.hub.bazaarflip.BazaarFlipConfig.getInstance().save());
            ctx.keybindExtra("AhFlipperTab", "AH Flipper", "AH Flipper Toggle Keybind",
                    () -> com.killer560.hub.ahflip.AhFlipConfig.getInstance().isFlipperEnabledRaw(),
                    on -> com.killer560.hub.ahflip.AhFlipConfig.getInstance().setFlipperEnabled(on),
                    () -> com.killer560.hub.ahflip.AhFlipConfig.getInstance().save());
        }
        ctx.config(com.killer560.hub.auction.AuctionConfig::load);
        ctx.config(com.killer560.hub.auction.AuctionHouseConfig::load);
        ctx.config(com.killer560.hub.bazaar.BazaarConfig::load);
        ctx.config(com.killer560.hub.bazaar.BazaarOrderHelperConfig::load);
        ctx.config(com.killer560.hub.bazaarflip.BazaarFlipConfig::load);
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register((h, s, mc) -> { com.killer560.hub.bazaarflip.BazaarFlipProfitLog.prefetch(); com.killer560.hub.bazaarflip.BazaarFlipNpcLimit.prefetch(); });
        ctx.config(com.killer560.hub.ahflip.AhFlipConfig::load);
        ctx.config(com.killer560.hub.bazaaradvisor.BazaarAdvisorConfig::load);
        ctx.config(com.killer560.hub.fliphub.FlipHubConfig::load);
        com.killer560.hub.auction.AuctionHouseFeature.register();
        com.killer560.hub.bazaar.BazaarFeature.register();
        com.killer560.hub.auction.ListingHelperFeature.register();
        com.killer560.hub.bazaarflip.BazaarFlipFeature.register();
        com.killer560.hub.bazaaradvisor.BazaarAdvisorFeature.register();
        com.killer560.hub.bazaaradvisor.BazaarAdvisorCommands.register();
        com.killer560.hub.bazaarflip.BazaarFlipCommands.register();
        com.killer560.hub.ahflip.AhFlipper.register();
        com.killer560.hub.fliphub.FlipHub.register();
    }
}
