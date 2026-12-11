package com.killer560.hub.itembrowser;

import com.killer560.hub.gui.tab.ItemBrowserTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Item Browser. */
public final class ItemBrowserModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", ItemBrowserTab::new);
        ItemBrowserFeature.register();
    }
}
