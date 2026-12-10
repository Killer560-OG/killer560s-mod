package com.killer560.hub.autocorrect;

import com.killer560.hub.gui.tab.AutoCorrectTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class AutoCorrectModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("autocorrect", "social/autocorrect");
        ctx.menuFile();
        ctx.card("Chat", AutoCorrectTab::new);
        ctx.config(AutoCorrectConfig::load);
        AutoCorrectFeature.register();
    }
}
