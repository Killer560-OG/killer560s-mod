package com.killer560.hub.routes;

import com.killer560.hub.gui.tab.WaypointRoutesTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Waypoint Routes. */
public final class RoutesModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", WaypointRoutesTab::new);
        ctx.config(WaypointRoutesConfig::load);
        WaypointRoutesFeature.register();
    }
}
