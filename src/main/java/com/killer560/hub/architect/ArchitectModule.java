package com.killer560.hub.architect;

import com.killer560.hub.gui.tab.ArchitectDraftTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Architect's First Draft. */
public final class ArchitectModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", ArchitectDraftTab::new);
        ctx.config(ArchitectDraftConfig::load);
        com.killer560.hub.architect.ArchitectDraftFeature.register();
    }
}
