package com.killer560.hub.carrytracker;

import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Carry Tracker, registered at its old place in the boot (ModBoot). */
public final class CarryTrackerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.card("Dungeons", com.killer560.hub.gui.tab.CarryTrackerTab::new);
        com.killer560.hub.hud.HudElementRegistry.register(new com.killer560.hub.carrytracker.CarryHud());
        com.killer560.hub.carrytracker.CarryCommands.register();
        com.killer560.hub.carrytracker.CarryTracker.register();
    }
}
