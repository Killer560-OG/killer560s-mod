package com.killer560.hub.modchat;

import com.killer560.hub.gui.tab.ModChatTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Mod Chat's card. The channel itself is in lib-social (every relay user needs the connection). */
public final class ModChatModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Chat", ModChatTab::new);
    }
}
