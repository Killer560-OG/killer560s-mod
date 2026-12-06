package com.killer560.hub.hidearmor;

import com.killer560.hub.gui.tab.HideArmorTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class HideArmorModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("hide-armor", "interface/hidearmor");
        ctx.menuFile();
        ctx.searchAlias("armor hider", "hide armor");
        ctx.searchAlias("see my skin", "hide armor");
        ctx.card("Cosmetics", HideArmorTab::new);
        ctx.config(HideArmorConfig::load);
    }
}
