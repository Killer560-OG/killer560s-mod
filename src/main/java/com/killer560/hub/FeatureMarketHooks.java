package com.killer560.hub;

import com.killer560.hub.auction.MarketHooks;
import com.killer560.hub.croesus.CroesusConfig;

/** Sets the market library's hooks from the features that answer them (docs/MODULES.md, "Market library"). */
final class FeatureMarketHooks {

    private FeatureMarketHooks() {
    }

    static void install() {
        if (com.killer560.hub.modules.Modules.installed("pricetooltip")) MarketHooks.pricesChanged = com.killer560.hub.pricetooltip.PriceTooltipFeature::invalidate;
        if (com.killer560.hub.modules.Modules.installed("croesus")) MarketHooks.chestEssence = () -> CroesusConfig.getInstance().isIncludeEssence();
        if (com.killer560.hub.modules.Modules.installed("croesus")) MarketHooks.chestSellOffer = () -> CroesusConfig.getInstance().getPriceMode().sellOffer();
        if (com.killer560.hub.modules.Modules.installed("pathfinding")) MarketHooks.profileChanged = com.killer560.hub.pathfinding.FairySoulStore::onProfileChanged;
    }
}
