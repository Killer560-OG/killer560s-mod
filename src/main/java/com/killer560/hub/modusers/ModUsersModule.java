package com.killer560.hub.modusers;

import com.killer560.hub.gui.tab.ModTagTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Mod User Tag. */
public final class ModUsersModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Cosmetics", ModTagTab::new);
        ctx.config(com.killer560.hub.modusers.ModUserConfig::load);
    }
}
