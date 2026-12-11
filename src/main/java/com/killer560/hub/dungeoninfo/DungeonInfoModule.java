package com.killer560.hub.dungeoninfo;

import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Dungeon Info and its Secrets HUD, registered at its old place in the boot (ModBoot). */
public final class DungeonInfoModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        com.killer560.hub.dungeoninfo.DungeonInfoFeature.register();
        com.killer560.hub.hud.HudElementRegistry.register(new com.killer560.hub.dungeoninfo.DungeonInfoFeature.SecretsHudElement());
    }
}
