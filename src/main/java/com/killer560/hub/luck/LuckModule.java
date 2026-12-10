package com.killer560.hub.luck;

import com.killer560.hub.gui.tab.LuckTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** How Lucky Are You. */
public final class LuckModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", LuckTab::new);
        ctx.config(LuckConfig::load);
        LuckFeature.register();
    }
}
