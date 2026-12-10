package com.killer560.hub.missingenchants;

import com.killer560.hub.gui.tab.MissingEnchantsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Missing Enchants. */
public final class MissingEnchantsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", MissingEnchantsTab::new);
        ctx.config(MissingEnchantsConfig::load);
        MissingEnchantsFeature.register();
    }
}
