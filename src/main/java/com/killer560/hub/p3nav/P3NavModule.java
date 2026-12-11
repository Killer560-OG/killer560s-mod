package com.killer560.hub.p3nav;

import com.killer560.hub.gui.tab.P3NavTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** P3 Navigation. */
public final class P3NavModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", P3NavTab::new);
        ctx.config(P3NavConfig::load);
        com.killer560.hub.p3nav.P3NavFeature.register();
    }
}
