package com.killer560.hub.itemalerts;

import com.killer560.hub.gui.tab.ItemAlertsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Item Alerts: Bottle Full Alert and Runebook Rarity Alert. */
public final class ItemAlertsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", ItemAlertsTab::new);
        ctx.config(ItemAlertsConfig::load);
        ItemAlertsFeature.register();
    }
}
