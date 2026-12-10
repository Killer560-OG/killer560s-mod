package com.killer560.hub.partycommands;

import com.killer560.hub.gui.tab.PartyCommandsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class PartyCommandsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("partycommands", "social/partycommands");
        ctx.menuFile();
        ctx.card("Chat", PartyCommandsTab::new);
        ctx.config(PartyCommandsConfig::load);
        PartyCommandsFeature.register();
    }
}
