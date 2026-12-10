package com.killer560.hub.tooltipscroll;

import com.killer560.hub.gui.tab.TooltipScrollTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Scrollable Tooltips. */
public final class TooltipScrollModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", TooltipScrollTab::new);
        ctx.config(TooltipScrollConfig::load);
        TooltipScrollFeature.register();
    }
}
