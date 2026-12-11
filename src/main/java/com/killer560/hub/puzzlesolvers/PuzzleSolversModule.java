package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.gui.tab.PuzzleSolversTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Every puzzle solver, one Puzzle Solvers card. */
public final class PuzzleSolversModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", PuzzleSolversTab::new);
        ctx.config(BeamsSolverConfig::load);
        ctx.config(BlazeSolverConfig::load);
        ctx.config(BoulderSolverConfig::load);
        ctx.config(IceFillSolverConfig::load);
        ctx.config(IcePathSolverConfig::load);
        ctx.config(TeleportMazeSolverConfig::load);
        ctx.config(TicTacToeSolverConfig::load);
        ctx.config(QuizSolverConfig::load);
        ctx.config(WaterSolverConfig::load);
        ctx.config(WeirdosSolverConfig::load);
        com.killer560.hub.puzzlesolvers.BoulderSolverFeature.register();
        com.killer560.hub.puzzlesolvers.QuizState.register();
        com.killer560.hub.puzzlesolvers.QuizLog.register();   // always on, log only
        com.killer560.hub.puzzlesolvers.QuizSolverFeature.register();
        HudElementRegistry.register(new com.killer560.hub.puzzlesolvers.QuizSolverFeature.TimerHudElement());
        com.killer560.hub.puzzlesolvers.IceFillSolverFeature.register();
        com.killer560.hub.puzzlesolvers.WeirdosSolverFeature.register();
    }

    /** The solvers that register after the auto puzzles, at their old place in the boot. */
    @Override
    public void at(String point) {
        if ("late".equals(point)) {
            late();
        }
    }

    public static void late() {
        com.killer560.hub.puzzlesolvers.WaterSolverFeature.register();
        com.killer560.hub.puzzlesolvers.BeamsSolverFeature.register();
        com.killer560.hub.puzzlesolvers.BlazeSolverFeature.register();
        com.killer560.hub.puzzlesolvers.TicTacToeSolverFeature.register();
        com.killer560.hub.puzzlesolvers.TeleportMazeSolverFeature.register();
        com.killer560.hub.puzzlesolvers.IcePathSolverFeature.register();
    }
}
