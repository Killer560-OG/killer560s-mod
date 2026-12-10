package com.killer560.hub.compactorpreview;

import com.killer560.hub.gui.tab.CompactorPreviewTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Compactor Preview. */
public final class CompactorPreviewModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", CompactorPreviewTab::new);
        ctx.config(CompactorPreviewConfig::load);
    }
}
