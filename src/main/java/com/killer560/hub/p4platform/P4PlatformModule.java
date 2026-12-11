package com.killer560.hub.p4platform;

import com.killer560.hub.gui.tab.P4PlatformHighlightTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** P4 Platform Highlight. */
public final class P4PlatformModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", P4PlatformHighlightTab::new);
        ctx.config(P4PlatformHighlightConfig::load);
        com.killer560.hub.p4platform.P4PlatformHighlightFeature.register();
    }
}
