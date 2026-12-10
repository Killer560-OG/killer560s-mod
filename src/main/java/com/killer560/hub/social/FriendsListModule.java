package com.killer560.hub.social;

import com.killer560.hub.gui.tab.FriendsListTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Friends List: /fl, /flcustom and the list sync. */
public final class FriendsListModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Social", FriendsListTab::new);
        FriendsListCommands.register();
        FriendsListSync.register();
    }
}
