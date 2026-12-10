package com.killer560.hub.collectiontracker;

import com.killer560.hub.gui.tab.CollectionTrackerTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Collection Tracker. */
public final class CollectionTrackerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", CollectionTrackerTab::new);
        ctx.config(CollectionTrackerConfig::load);
        CollectionTracker.register();
    }
}
