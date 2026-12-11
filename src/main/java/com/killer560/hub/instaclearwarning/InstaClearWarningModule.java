package com.killer560.hub.instaclearwarning;

import com.killer560.hub.gui.tab.InstaClearWarningTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Insta Clear Warning and Block Insta Clear. */
public final class InstaClearWarningModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", InstaClearWarningTab::new);
        ctx.config(InstaClearWarningConfig::load);
        InstaClearWarningFeature.register();
        BlockInstaClear.register();
        HudElementRegistry.register(InstaClearWarningFeature.HUD);
    }
}
