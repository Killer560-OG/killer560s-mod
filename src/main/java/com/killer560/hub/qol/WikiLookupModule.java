package com.killer560.hub.qol;

import com.killer560.hub.gui.tab.WikiLookupTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Wiki Lookup. */
public final class WikiLookupModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", WikiLookupTab::new);
        ctx.config(WikiLookupConfig::load);
        WikiLookupFeature.register();
    }
}
