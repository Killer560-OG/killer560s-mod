package com.killer560.hub.blacklist;

import com.killer560.hub.gui.tab.PlayerBlacklistTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Player Blacklist. */
public final class BlacklistModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", PlayerBlacklistTab::new);
        ctx.config(PlayerBlacklist::load);
        ctx.searchAlias("block player", "player blacklist");
        ctx.searchAlias("ban list", "player blacklist");
        ctx.searchCommand("blacklist", "PlayerBlacklistTab");
        BlacklistFeature.register();
    }
}
