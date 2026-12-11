package com.killer560.hub.autosell;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoSellTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auto Sell and Quick Drop (card on the cheat build only). */
public final class AutoSellModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Items", AutoSellTab::new);
        }
        ctx.config(com.killer560.hub.autosell.AutoSellConfig::load);
        AutoSellFeature.register();
        QuickDropFeature.register();
        AutoSellCommands.register();
        AutoSellToggleKey.register();
    }
}
