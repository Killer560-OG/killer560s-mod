package com.killer560.hub.gui.tab;

import com.killer560.hub.puzzlesolvers.WeirdosSolverConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Weirdos Solver settings, see {@link com.killer560.hub.puzzlesolvers.WeirdosSolverFeature}'s class doc for the dialogue matching. */
public class WeirdosSolverTab extends BaseTab {

    public WeirdosSolverTab() {
        super("Weirdos Solver");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        WeirdosSolverConfig cfg = WeirdosSolverConfig.getInstance();

        if (masterClosed(widgets, "Weirdos Solver", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        SolverEspRows.append(widgets, com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.WEIRDOS, contentX, contentWidth, y, true);
        SolverEspRows.after(widgets, py -> onOffButton("Show Ruled-Out Chests", cfg::isShowWrongChests, cfg::setShowWrongChests, cfg::save,
                null, contentX, py, contentWidth, 18));

        dependents(widgets, requestRebuild, "Solver Highlight", "Solver *");
        dependents(widgets, requestRebuild, "Show Ruled-Out Chests", "Solver Wrong Chest Color");
        return widgets;
    }
}
