package com.killer560.hub.cringe;

import com.killer560.hub.gui.tab.CringeTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class CringeModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("cringe", "social/cringe");
        ctx.menuFile();
        ctx.card("Chat", CringeTab::new);
        ctx.config(CringeConfig::load);
        ctx.derived(CringeLines::load);
        ctx.searchCommand("cringe", "CringeTab");
        CringeFeature.registerCommand();
    }
}
