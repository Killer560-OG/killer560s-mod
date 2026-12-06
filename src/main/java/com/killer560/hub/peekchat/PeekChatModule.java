package com.killer560.hub.peekchat;

import com.killer560.hub.gui.tab.PeekChatTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.util.FeatureGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

public final class PeekChatModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("peekchat", "social/peekchat");
        ctx.menuFile();
        ctx.card("Chat", PeekChatTab::new);
        ctx.config(PeekChatConfig::load);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PeekChatFeature.tick", PeekChatFeature::tick));
    }
}
