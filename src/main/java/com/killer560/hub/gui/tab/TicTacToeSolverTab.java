package com.killer560.hub.gui.tab;

import com.killer560.hub.puzzlesolvers.TicTacToeSolverConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Tic Tac Toe Solver settings - see {@link com.killer560.hub.puzzlesolvers.TicTacToeSolverFeature}. */
public class TicTacToeSolverTab extends BaseTab {

    public TicTacToeSolverTab() {
        super("Tic Tac Toe Solver");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        TicTacToeSolverConfig cfg = TicTacToeSolverConfig.getInstance();

        if (masterClosed(widgets, "Tic Tac Toe Solver", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        widgets.add(onOffButton("Prevent Misclicks", cfg::isPreventMisclicks, cfg::setPreventMisclicks, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Sneak To Override", cfg::isSneakOverride, cfg::setSneakOverride, cfg::save,
                null, contentX, y, contentWidth, 18));

        SolverEspRows.append(widgets, com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.TIC_TAC_TOE, contentX, contentWidth, y, true);
        SolverEspRows.after(widgets, py -> onOffButton("Show Prediction", cfg::isShowPrediction, cfg::setShowPrediction, cfg::save,
                null, contentX, py, contentWidth, 18));

        dependents(widgets, requestRebuild, "Solver Highlight", "Solver *");
        return widgets;
    }
}
