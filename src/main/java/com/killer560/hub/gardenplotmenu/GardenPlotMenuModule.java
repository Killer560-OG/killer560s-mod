package com.killer560.hub.gardenplotmenu;

import com.killer560.hub.gui.tab.GardenPlotMenuTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Garden Plot Menu (an Items card); on the Remove for 2.0 list, so a testing jar leaves it out ({@link GardenPlotMenu#AVAILABLE}). */
public final class GardenPlotMenuModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        if (!GardenPlotMenu.AVAILABLE) {
            return;
        }
        ctx.card("Items", GardenPlotMenuTab::new);
        ctx.config(GardenPlotMenuConfig::load);
        GardenPlotMenu.register();
    }
}
