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
        PuzzleHooks.autoPlays = room -> AutoPuzzlesConfig.getInstance().playsRaw(room);
        PuzzleHooks.waterWarps = () -> AutoPuzzlesConfig.getInstance().isEtherwarpReposition();
        PuzzleHooks.waterChest = AutoWater::playsBoard;
        PuzzleHooks.what = AutoPuzzleActivity::what;
        PuzzleHooks.note = AutoPuzzleActivity::note;
        com.killer560.hub.dungeon.SimHost.puzzleFailed = AutoPuzzleActivity::simFailed;
        PuzzleHooks.boulderPosition = AutoBoulder::onServerPosition;
        PuzzleHooks.awaitsChest = AutoBoulder::awaits;
        PuzzleHooks.beamsSound = AutoBeams::onSound;
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoPuzzlesTab::new);
            // Every world change resets all of them: loading them took 15 to 29 ms of the first world's first tick.
            com.killer560.hub.util.AfterStartup.load(() -> java.util.List.of(AutoWeirdos.class, AutoBlaze.class, AutoBeams.class,
                    AutoIcePath.class, AutoBoulder.class, AutoWater.class, AutoTicTacToe.class, AutoTeleportMaze.class, AutoIceFill.class));
        }
        com.killer560.hub.puzzlesolvers.QuizSolverFeature.autoQuiz = () -> AutoPuzzlesConfig.getInstance().isAutoQuizEnabled();
        AutoPuzzlesFeature.register();
    }
}
