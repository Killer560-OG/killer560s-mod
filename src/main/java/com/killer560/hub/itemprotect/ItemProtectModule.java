package com.killer560.hub.itemprotect;

import com.killer560.hub.gui.tab.ItemProtectTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Item Protection. */
public final class ItemProtectModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", ItemProtectTab::new);
        ItemProtectFeature.register();
    }
}
