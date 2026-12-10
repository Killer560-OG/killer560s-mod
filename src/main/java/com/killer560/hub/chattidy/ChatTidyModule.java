package com.killer560.hub.chattidy;

import com.killer560.hub.gui.tab.ChatHiderTab;
import com.killer560.hub.gui.tab.CopyChatTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class ChatTidyModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("chattidy", "social/chattidy");
        ctx.path("copychat", "social/copychat");
        ctx.menuFile();
        ctx.card("Chat", ChatHiderTab::new);
        ctx.card("Chat", CopyChatTab::new);
        ctx.config(ChatTidyConfig::load);
        ctx.config(com.killer560.hub.copychat.CopyChatConfig::load);
        ChatTidy.register();
    }
}
