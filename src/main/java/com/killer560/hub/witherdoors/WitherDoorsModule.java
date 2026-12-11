package com.killer560.hub.witherdoors;

import com.killer560.hub.gui.tab.WitherDoorsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Wither Doors. */
public final class WitherDoorsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", WitherDoorsTab::new);
        ctx.config(WitherDoorsConfig::load);
        WitherDoorsFeature.register();
    }
}
