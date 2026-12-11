package com.killer560.hub.ticktimers;

import com.killer560.hub.gui.tab.TickTimersTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Tick Timers. */
public final class TickTimersModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", TickTimersTab::new);
        ctx.config(TickTimersConfig::load);
        TickTimersFeature.register();
        HudElementRegistry.register(new TickTimersFeature.TickTimersHudElement());
    }
}
