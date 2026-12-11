package com.killer560.hub.reforge;

import com.killer560.hub.gui.tab.ReforgeHelperTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Reforge Helper. */
public final class ReforgeModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", ReforgeHelperTab::new);
        ctx.config(ReforgeHelperConfig::load);
        ReforgeHelperFeature.register();
    }
}
