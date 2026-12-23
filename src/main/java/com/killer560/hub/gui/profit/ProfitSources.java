package com.killer560.hub.gui.profit;

import com.killer560.hub.BuildVariant;

/** The screen and summary line of each {@link ProfitTracker}, from the features that keep the records. */
public final class ProfitSources {

    private ProfitSources() {
    }

    public static void install() {
        if (com.killer560.hub.modules.Modules.installed("croesus")) {
            // A constructor reference, not a lambda: "return new XScreen(..)" as a Screen loads XScreen to verify this class.
            ProfitTracker.source(ProfitTracker.CROESUS, com.killer560.hub.croesus.CroesusTrackerScreen::new, ProfitSources::croesusSummary);
            ProfitTracker.source(ProfitTracker.FLOORS, BestFloorProfitScreen::new, ProfitSources::floorsSummary);
        }
        if (com.killer560.hub.modules.Modules.installed("experiments")) {
            ProfitTracker.source(ProfitTracker.EXPERIMENTS, ExperimentsProfitScreen::new, ProfitSources::experimentsSummary);
        }
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ProfitTracker.source(ProfitTracker.BAZAAR_FLIP, BazaarFlipProfitScreen::new, ProfitSources::bazaarFlipSummary);
        }
    }

    private static ProfitTracker.Summary bazaarFlipSummary() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return new ProfitTracker.Summary("", ProfitPanels.DIM);
        }
        com.killer560.hub.bazaarflip.BazaarFlipProfitLog.Totals t = com.killer560.hub.bazaarflip.BazaarFlipProfitLog
                .totals(com.killer560.hub.bazaarflip.BazaarFlipProfitLog.scope());
        if (t.cycles() == 0) {
            return new ProfitTracker.Summary("No flips finished yet", ProfitPanels.DIM);
        }
        long net = Math.round(t.net());
        return new ProfitTracker.Summary(ProfitPanels.signedCoins(net) + " net, " + t.cycles() + " cycles",
                net >= 0 ? ProfitPanels.GOOD : ProfitPanels.BAD);
    }

    private static ProfitTracker.Summary croesusSummary() {
        long profit = 0;
        int chests = 0;
        for (java.util.Map.Entry<String, com.killer560.hub.croesus.CroesusProfitLog.Totals> e : com.killer560.hub.croesus.CroesusProfitLog.allTime().entrySet()) {
            if (com.killer560.hub.croesus.CroesusProfitLog.ALL.equals(e.getKey())) {
                continue; // a roll-up of the rest
            }
            profit += e.getValue().profit;
            chests += e.getValue().chests;
        }
        if (chests == 0) {
            return new ProfitTracker.Summary("Nothing claimed yet", ProfitPanels.DIM);
        }
        return new ProfitTracker.Summary(ProfitPanels.signedCoins(profit) + " profit, " + chests + " chests",
                profit >= 0 ? ProfitPanels.GOOD : ProfitPanels.BAD);
    }

    private static ProfitTracker.Summary floorsSummary() {
        java.util.List<FloorRates.Row> rows = FloorRates.live(false);
        if (rows.isEmpty() || !rows.get(0).enough()) {
            return new ProfitTracker.Summary("Not enough data yet", ProfitPanels.DIM);
        }
        return new ProfitTracker.Summary(rows.get(0).floor() + " is best: " + ProfitPanels.coins(rows.get(0).perHour()) + "/h",
                ProfitPanels.GOOD);
    }

    private static ProfitTracker.Summary experimentsSummary() {
        long sessions = com.killer560.hub.experiments.ExperimentsProfitTracker.getTotalSessions();
        if (sessions == 0) {
            return new ProfitTracker.Summary("No experiments logged yet", ProfitPanels.DIM);
        }
        return new ProfitTracker.Summary(com.killer560.hub.experiments.ExperimentsProfitTracker.formatShort(com.killer560.hub.experiments.ExperimentsProfitTracker.getTotalValueCoins())
                + " coins, " + sessions + " experiments", ProfitPanels.GOOD);
    }
}
