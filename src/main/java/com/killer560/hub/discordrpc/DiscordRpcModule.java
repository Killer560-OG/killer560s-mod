package com.killer560.hub.discordrpc;

import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Discord Rich Presence, registered at its old place in the boot (ModBoot). */
public final class DiscordRpcModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.homeCard(30, com.killer560.hub.gui.tab.DiscordRpcTab::new);
        com.killer560.hub.discordrpc.DiscordRpcFeature.register();
    }
}
