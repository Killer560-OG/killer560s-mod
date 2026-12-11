package com.killer560.hub.blessings;

import com.killer560.hub.gui.tab.BlessingsTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Blessings HUD. */
public final class BlessingsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", BlessingsTab::new);
        ctx.config(BlessingsConfig::load);
        com.killer560.hub.blessings.BlessingsFeature.register();
        HudElementRegistry.register(com.killer560.hub.blessings.BlessingsFeature.HUD);
    }
}
