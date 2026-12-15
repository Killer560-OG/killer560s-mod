package com.killer560.hub.gui.tab;

import com.killer560.hub.puzzlesolvers.QuizSolverConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Quiz Solver settings - see {@link com.killer560.hub.puzzlesolvers.QuizSolverFeature}'s class doc for
 *  the real trivia-answer database this is built on. */
public class QuizSolverTab extends BaseTab {

    public QuizSolverTab() {
        super("Quiz Solver");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        QuizSolverConfig cfg = QuizSolverConfig.getInstance();

        if (masterClosed(widgets, "Quiz Solver", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        // Only drops his own click on a wrong answer once the right one is known (nothing is sent), so legit.
        widgets.add(onOffButton("Block Wrong Answers", cfg::isBlockWrongAnswers, cfg::setBlockWrongAnswers, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Sneak To Override", cfg::isSneakOverride, cfg::setSneakOverride, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Quiz Timer", cfg::isShowTimer, cfg::setShowTimer, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;

        SolverEspRows.append(widgets, com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.QUIZ, contentX, contentWidth, y, true);

        dependents(widgets, requestRebuild, "Solver Highlight", "Solver *");
        return widgets;
    }
}
