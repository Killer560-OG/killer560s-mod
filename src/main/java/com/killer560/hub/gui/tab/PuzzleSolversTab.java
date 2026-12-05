package com.killer560.hub.gui.tab;

import java.util.List;

/** Folder tab grouping every puzzle/boss solver's world highlight inside Dungeon. Auto Puzzles (the cheat-only half that plays the
 *  puzzle) is deliberately NOT in this list; it stays its own entry directly under {@link DungeonTab}. */
public class PuzzleSolversTab extends FolderTab {

    public PuzzleSolversTab() {
        super("Puzzle Solvers", List.of(
                new BoulderSolverTab(),
                new QuizSolverTab(),
                new IceFillSolverTab(),
                new IcePathSolverTab(),
                new WeirdosSolverTab(),
                new WaterSolverTab(),
                new BeamsSolverTab(),
                new BlazeSolverTab(),
                new TicTacToeSolverTab(),
                new TeleportMazeSolverTab()
        ));
    }
}
