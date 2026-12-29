package com.killer560.hub.pathfinding;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoFairySoulsTab;
import com.killer560.hub.gui.tab.PathfindingTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.util.AfterStartup;

/** Pathfinding and Auto Fairy Souls. */
public final class PathfindingModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        PathfindingFeature.register();
        ctx.config(PathfindingConfig::load);
        ctx.card("Misc", PathfindingTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Misc", AutoFairySoulsTab::new);
            AfterStartup.loadPackage("pathfinding"); // Auto Livid's first walk loaded and used them in one tick of 96 ms
        }
    }
}
