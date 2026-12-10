package com.killer560.hub.emotes;

import com.killer560.hub.gui.tab.ChatEmotesTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class EmotesModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("emotes", "social/emotes");
        ctx.menuFile();
        ctx.card("Chat", ChatEmotesTab::new);
        ctx.config(ChatEmoteConfig::load);
    }
}
