package com.killer560.hub.gui.profit;

import com.killer560.hub.BuildVariant;

/** The screen and summary line of each {@link ProfitTracker}, from the features that keep the records. */
public final class ProfitSources {

    private ProfitSources() {
    }

    public static void install() {
        ProfitTracker.source(ProfitTracker.CROESUS, parent -> new com.killer560.hub.croesus.CroesusTrackerScreen(parent,
                com.killer560.hub.croesus.CroesusTrackerScreen.View.OVERVIEW), ProfitSources::croesusSummary);
        ProfitTracker.source(ProfitTracker.FLOORS, BestFloorProfitScreen::new, ProfitSources::floorsSummary);
        ProfitTracker.source(ProfitTracker.EXPERIMENTS, ExperimentsProfitScreen::new, ProfitSources::experimentsSummary);
        ProfitTracker.source(ProfitTracker.LUCK, com.killer560.hub.luck.LuckScreen::new, ProfitSources::luckSummary);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ProfitTracker.source(ProfitTracker.BAZAAR_FLIP, BazaarFlipProfitScreen::new, ProfitSources::bazaarFlipSummary);
        }
        ProfitTracker.source(ProfitTracker.MINING, MiningProfitScreen::new, ProfitSources::miningSummary);
        ProfitTracker.source(ProfitTracker.NUCLEUS, NucleusProfitScreen::new, ProfitSources::nucleusSummary);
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

    private static ProfitTracker.Summary miningSummary() {
        boolean on = com.killer560.hub.mining.profit.MiningProfitConfig.getInstance().isEnabledRaw();
        if (com.killer560.hub.mining.profit.MiningProfitTracker.getActiveMs() <= 0
                && com.killer560.hub.mining.profit.MiningProfitTracker.getTotalValueCoins() <= 0) {
            return new ProfitTracker.Summary(on ? "Nothing tracked yet" : "Tracker is off", ProfitPanels.DIM);
        }
        return new ProfitTracker.Summary(com.killer560.hub.mining.profit.MiningItemPricer.shortNumber(
                com.killer560.hub.mining.profit.MiningProfitTracker.getCoinsPerHour()) + " coins/hour, "
                + com.killer560.hub.mining.profit.MiningItemPricer.shortNumber(
                        com.killer560.hub.mining.profit.MiningProfitTracker.getTotalValueCoins()) + " total",
                ProfitPanels.GOOD);
    }

    private static ProfitTracker.Summary nucleusSummary() {
        long runs = com.killer560.hub.mining.nucleus.NucleusRunProfitTracker.getRunsCompleted();
        if (runs == 0) {
            return new ProfitTracker.Summary("No runs yet", ProfitPanels.DIM);
        }
        return new ProfitTracker.Summary(runs + " runs, " + com.killer560.hub.mining.profit.MiningItemPricer.shortNumber(
                com.killer560.hub.mining.nucleus.NucleusRunProfitTracker.getCoinsPerRun()) + " coins/run",
                ProfitPanels.GOOD);
    }

    private static ProfitTracker.Summary luckSummary() {
        com.killer560.hub.luck.LuckConfig cfg = com.killer560.hub.luck.LuckConfig.getInstance();
        com.killer560.hub.luck.LuckStore.Summary s = com.killer560.hub.luck.LuckStore.summarize(
                com.killer560.hub.luck.LuckStore.rows(null, cfg.getChestOdds(), false));
        if (s.drops() == 0) {
            return new ProfitTracker.Summary("Nothing tracked yet", ProfitPanels.DIM);
        }
        int pct = (int) Math.round(s.meanPercentile() * 100);
        return new ProfitTracker.Summary(pct + "% luck, " + s.got() + " drops vs " + com.killer560.hub.luck.LuckMath.expected(s.expected())
                + " expected", pct >= 50 ? ProfitPanels.GOOD : ProfitPanels.BAD);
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
