package com.killer560.hub.gui.tab;

import com.killer560.hub.p4platform.P4PlatformHighlightConfig;
import com.killer560.hub.puzzlesolvers.SolverEspConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** P4 Platform Highlight settings: highlights the 3x3 to mine after Goldor dies, see
 *  {@link com.killer560.hub.p4platform.P4PlatformHighlightFeature}. */
public class P4PlatformHighlightTab extends BaseTab {

    public P4PlatformHighlightTab() {
        super("P4 Platform Highlight");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        P4PlatformHighlightConfig cfg = P4PlatformHighlightConfig.getInstance();

        if (masterClosed(widgets, "P4 Platform Highlight", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        // The same highlight rows as the solvers: highlight switch, through walls, style, color, line width.
        SolverEspRows.append(widgets, SolverEspConfig.Solver.P4_PLATFORM, contentX, contentWidth, y, true);

        dependents(widgets, requestRebuild, "Solver Highlight", "Solver *");
        return widgets;
    }
}
