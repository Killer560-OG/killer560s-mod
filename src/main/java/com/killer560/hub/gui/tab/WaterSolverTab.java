package com.killer560.hub.gui.tab;

import com.killer560.hub.puzzlesolvers.WaterReplanner;
import com.killer560.hub.puzzlesolvers.WaterSolverConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Water Board Solver settings, see {@link com.killer560.hub.puzzlesolvers.WaterSolverFeature}'s class doc for the lever-timing database. */
public class WaterSolverTab extends BaseTab {

    public WaterSolverTab() {
        super("Water Board Solver");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        WaterSolverConfig cfg = WaterSolverConfig.getInstance();

        if (masterClosed(widgets, "Water Board Solver", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        // Optimized solutions: the alternate lever-timing set.
        widgets.add(onOffButton("Optimized Solutions", cfg::isOptimizedPath, cfg::setOptimizedPath, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        if (cfg.isOptimizedPath() || isSearchScan()) {
            SolverEspRows.after(widgets, py -> valueSlider(contentX, py, contentWidth, "Timing Precision", " s", 0,
                    WaterReplanner.WIDEST / 20.0, 0.05, 2, () -> cfg.getPrecisionTicks() / 20.0,
                    v -> cfg.setPrecisionTicks((int) Math.round(v * 20)), cfg::save));
        }

        SolverEspRows.after(widgets, py -> valueSlider(contentX, py, contentWidth, "Replan Reaction Time", " s", 0,
                WaterSolverConfig.MAX_REPLAN_REACTION / 20.0, 0.25, 2, () -> cfg.getReplanReactionTicks() / 20.0,
                v -> cfg.setReplanReactionTicks((int) Math.round(v * 20)), cfg::save));

        SolverEspRows.append(widgets, com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.WATER, contentX, contentWidth, y, true);
        SolverEspRows.after(widgets, py -> onOffButton("Show Tracer", cfg::isShowTracer, cfg::setShowTracer, cfg::save,
                null, contentX, py, contentWidth, 18));
        SolverEspRows.after(widgets, py -> onOffButton("Crosshair Tracer", cfg::isCrosshairTracer, cfg::setCrosshairTracer,
                cfg::save, null, contentX, py, contentWidth, 18));

        dependents(widgets, requestRebuild, "Solver Highlight", "Solver *");
        return widgets;
    }
}
