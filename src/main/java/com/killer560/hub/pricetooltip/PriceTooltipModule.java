package com.killer560.hub.pricetooltip;

import com.killer560.hub.gui.tab.PriceTooltipTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Price Tooltip. */
public final class PriceTooltipModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", PriceTooltipTab::new);
    }
}
