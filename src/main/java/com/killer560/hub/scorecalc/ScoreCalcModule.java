package com.killer560.hub.scorecalc;

import com.killer560.hub.gui.tab.ScoreCalculatorTab;
import com.killer560.hub.gui.tab.ScoreWarningTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Score Calculator and Score Warnings. */
public final class ScoreCalcModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", ScoreCalculatorTab::new);
        ctx.card("Dungeons", ScoreWarningTab::new);
        ctx.config(ScoreCalculatorConfig::load);
        com.killer560.hub.scorecalc.ScoreCalculatorFeature.register();
        com.killer560.hub.dungeon.SimHost.newMap = com.killer560.hub.scorecalc.ScoreCalculatorFeature::newMap;
        // The blaze and beams rooms must be known for them to count the moment they are done.
        com.killer560.hub.livemap.LiveMapFeature.addScanConsumer("PuzzleScore", ScoreCalculatorFeature::estimateWanted);
        com.killer560.hub.util.ReaderHooks.SOUND.add(EarlyCounts::onSound);
        HudElementRegistry.register(com.killer560.hub.scorecalc.ScoreCalculatorFeature.ScoreHudElement.INSTANCE);
    }
}
