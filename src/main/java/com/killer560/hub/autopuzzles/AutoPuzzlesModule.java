package com.killer560.hub.autopuzzles;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoPuzzlesTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/**
 * Auto Puzzles (cheat): the puzzle autos. Registered at its old place in the boot (Modules.loadHere), so its tick handlers
 * keep their order against Auto Clear's Defend Melee and every other feature. Other code asks it through {@link PuzzleHooks}.
 */
public final class AutoPuzzlesModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        PuzzleHooks.working = AutoPuzzleActivity::isWorking;
        PuzzleHooks.workingOn = AutoPuzzleActivity::isWorking;
        PuzzleHooks.autoWater = () -> AutoPuzzlesConfig.getInstance().isAutoWaterRaw();
        PuzzleHooks.waterWarps = () -> AutoPuzzlesConfig.getInstance().isEtherwarpReposition();
        PuzzleHooks.waterChest = AutoWater::playsBoard;
        PuzzleHooks.what = AutoPuzzleActivity::what;
        PuzzleHooks.note = AutoPuzzleActivity::note;
        com.killer560.hub.dungeon.SimHost.puzzleFailed = AutoPuzzleActivity::simFailed;
        PuzzleHooks.boulderPosition = AutoBoulder::onServerPosition;
        PuzzleHooks.beamsSound = AutoBeams::onSound;
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoPuzzlesTab::new);
        }
        com.killer560.hub.puzzlesolvers.QuizSolverFeature.autoQuiz = () -> AutoPuzzlesConfig.getInstance().isAutoQuizEnabled();
        AutoPuzzlesFeature.register();
    }
}
