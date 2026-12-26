package com.killer560.hub.lagcost;

import com.killer560.hub.gui.tab.LagCostTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Lag Cost. */
public final class LagCostModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.path("lagcost", "dungeons/lagcost");
        ctx.card("Dungeons", LagCostTab::new);
        for (String typed : new String[]{"time lost to lag", "lost time", "server lag", "connection lag"}) {
            ctx.searchAlias(typed, "lag cost");
        }
        LagCost.register();
    }
}
