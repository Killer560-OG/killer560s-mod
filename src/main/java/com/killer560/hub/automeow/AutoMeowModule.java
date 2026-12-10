package com.killer560.hub.automeow;

import com.killer560.hub.gui.tab.AutoMeowTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class AutoMeowModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("automeow", "social/automeow");
        ctx.menuFile();
        ctx.card("Chat", AutoMeowTab::new);
        ctx.config(AutoMeowConfig::load);
        AutoMeowFeature.register();
    }
}
