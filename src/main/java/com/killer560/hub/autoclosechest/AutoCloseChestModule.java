package com.killer560.hub.autoclosechest;

import com.killer560.hub.gui.tab.AutoCloseChestTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auto Close Chest. */
public final class AutoCloseChestModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", AutoCloseChestTab::new);
        ctx.config(AutoCloseChestConfig::load);
        com.killer560.hub.autoclosechest.AutoCloseChestClick.register();
    }
}
