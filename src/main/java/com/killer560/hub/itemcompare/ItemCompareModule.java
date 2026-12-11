package com.killer560.hub.itemcompare;

import com.killer560.hub.gui.tab.ItemCompareTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Item Compare. */
public final class ItemCompareModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", ItemCompareTab::new);
        ctx.config(ItemCompareConfig::load);
        ItemCompareFeature.register();
    }
}
