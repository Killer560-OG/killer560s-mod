package com.killer560.hub.chathistory;

import com.killer560.hub.gui.tab.ChatHistoryTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class ChatHistoryModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("chathistory", "social/chathistory");
        ctx.menuFile();
        ctx.card("Chat", ChatHistoryTab::new);
        ctx.config(ChatHistoryConfig::load);
    }
}
