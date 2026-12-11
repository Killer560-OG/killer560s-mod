package com.killer560.hub.storagesearch;

import com.killer560.hub.gui.tab.StorageSearchTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Storage Search. */
public final class StorageSearchModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", StorageSearchTab::new);
        ctx.config(com.killer560.hub.storagesearch.StorageSearchConfig::load);
        StorageSearchFeature.register();
    }
}
