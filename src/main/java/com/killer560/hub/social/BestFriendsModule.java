package com.killer560.hub.social;

import com.killer560.hub.gui.tab.BestFriendsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Best Friends: the party time tracker and /bestfriends. */
public final class BestFriendsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Social", BestFriendsTab::new);
        ctx.config(BestFriendsConfig::load);
        BestFriendsTracker.register();
        BestFriendsCommands.register();
    }
}
