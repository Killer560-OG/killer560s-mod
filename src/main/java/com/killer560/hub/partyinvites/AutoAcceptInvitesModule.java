package com.killer560.hub.partyinvites;

import com.killer560.hub.gui.tab.AutoAcceptInvitesTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auto Accept Invites. */
public final class AutoAcceptInvitesModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Social", AutoAcceptInvitesTab::new);
        ctx.config(AutoAcceptInvitesConfig::load);
        AutoAcceptInvitesFeature.register();
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register((h, s, mc) -> GuildMembers.prefetch());
    }
}
