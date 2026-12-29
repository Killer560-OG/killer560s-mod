package com.killer560.hub.scoreboard;

import com.killer560.hub.auction.MarketHooks;
import com.killer560.hub.gui.tab.CustomScoreboardTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import java.util.Locale;

/** Custom Scoreboard. */
public final class ScoreboardModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("HUD", CustomScoreboardTab::new);
        ctx.config(CustomScoreboardConfig::load);
        ctx.derived(ScoreboardBackgroundImage::reload);
        MarketHooks.mayorShown = () -> CustomScoreboardConfig.getInstance().isEntryEnabled(ScoreboardEntry.MAYOR);
        MarketHooks.bitsRaw = ChunkedStat::bitsRaw;
        MarketHooks.powder = ScoreboardEntry::powderAmounts;
        ReportLines.install();
        CustomScoreboardFeature.register();
        com.killer560.hub.util.AfterStartup.loadPackage("scoreboard");
        HudElementRegistry.register(CustomScoreboardFeature.Element.INSTANCE);
        // The editor's "+ <name>" buttons; a currency is both a line and a Chunked Stat, so one wording fits both.
        for (ScoreboardEntry e : ScoreboardEntry.values()) {
            addTip(ctx, e.label);
        }
        for (ScoreboardEvent e : ScoreboardEvent.values()) {
            addTip(ctx, e.label);
        }
        for (ChunkedStat s : ChunkedStat.values()) {
            addTip(ctx, s.label);
        }
    }

    private static void addTip(ModuleContext ctx, String name) {
        ctx.tooltip("custom scoreboard/+ " + name.toLowerCase(Locale.ROOT),
                "Puts " + name + " back at the bottom of this list; drag it up from there.");
    }
}
