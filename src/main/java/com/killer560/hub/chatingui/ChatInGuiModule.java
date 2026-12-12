package com.killer560.hub.chatingui;

import com.killer560.hub.gui.tab.ChatInGuiTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Chat In Menus. */
public final class ChatInGuiModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("chatingui", "social/chatingui");
        ctx.menuFile();
        ctx.card("Chat", ChatInGuiTab::new);
        ctx.config(ChatInGuiConfig::load);
        ChatInGuiFeature.register();
    }
}
