package com.killer560.hub.chattabs;

import com.killer560.hub.gui.tab.ChatTabsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class ChatTabsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("chattabs", "social/chattabs");
        ctx.menuFile();
        ctx.card("Chat", ChatTabsTab::new);
        ctx.config(ChatTabsConfig::load);
        ChatTabsFeature.register();
    }
}
