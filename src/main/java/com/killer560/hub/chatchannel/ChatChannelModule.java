package com.killer560.hub.chatchannel;

import com.killer560.hub.gui.tab.ChatChannelTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class ChatChannelModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("chatchannel", "social/chatchannel");
        ctx.menuFile();
        ctx.card("Chat", ChatChannelTab::new);
        ctx.config(ChatChannelConfig::load);
        HudElementRegistry.register(ChatChannelFeature.HUD);
        ChatChannelFeature.register();
    }
}
