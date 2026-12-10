package com.killer560.hub;

import com.killer560.hub.auction.MarketHooks;
import com.killer560.hub.croesus.CroesusConfig;

/** Sets the market library's hooks from the features that answer them (docs/MODULES.md, "Market library"). */
final class LegacyMarketHooks {

    private LegacyMarketHooks() {
    }

    static void install() {
        MarketHooks.pricesChanged = com.killer560.hub.pricetooltip.PriceTooltipFeature::invalidate;
        MarketHooks.chestEssence = () -> CroesusConfig.getInstance().isIncludeEssence();
        MarketHooks.chestSellOffer = () -> CroesusConfig.getInstance().getPriceMode().sellOffer();
        MarketHooks.profileChanged = com.killer560.hub.pathfinding.FairySoulStore::onProfileChanged;
    }
}
