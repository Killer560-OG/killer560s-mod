package com.killer560.hub;

import com.killer560.hub.auction.MarketHooks;
import com.killer560.hub.croesus.CroesusConfig;
import com.killer560.hub.scoreboard.ChunkedStat;
import com.killer560.hub.scoreboard.CustomScoreboardConfig;
import com.killer560.hub.scoreboard.ScoreboardEntry;

/** Sets the market library's hooks from the features that answer them (docs/MODULES.md, "Market library"). */
final class LegacyMarketHooks {

    private LegacyMarketHooks() {
    }

    static void install() {
        MarketHooks.pricesChanged = com.killer560.hub.pricetooltip.PriceTooltipFeature::invalidate;
        MarketHooks.chestEssence = () -> CroesusConfig.getInstance().isIncludeEssence();
        MarketHooks.chestSellOffer = () -> CroesusConfig.getInstance().getPriceMode().sellOffer();
        MarketHooks.mayorShown = () -> CustomScoreboardConfig.getInstance().isEntryEnabled(ScoreboardEntry.MAYOR);
        MarketHooks.bitsRaw = ChunkedStat::bitsRaw;
        MarketHooks.powder = ScoreboardEntry::powderAmounts;
        MarketHooks.profileChanged = com.killer560.hub.pathfinding.FairySoulStore::onProfileChanged;
    }
}
