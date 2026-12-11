package com.killer560.hub.p3status;

import com.killer560.hub.gui.tab.P3StatusTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** P3 Status. */
public final class P3StatusModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", P3StatusTab::new);
        ctx.config(P3StatusConfig::load);
        com.killer560.hub.p3status.P3StatusFeature.register();
        HudElementRegistry.register(com.killer560.hub.p3status.P3StatusFeature.HUD);
    }
}
