package com.killer560.hub.smoothtp;

import com.killer560.hub.gui.tab.SmoothTeleportTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Smooth Teleport. */
public final class SmoothTpModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", SmoothTeleportTab::new);
        ctx.config(SmoothTeleportConfig::load);
        SmoothTeleport.register();
    }
}
