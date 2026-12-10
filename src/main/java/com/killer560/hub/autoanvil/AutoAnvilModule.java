package com.killer560.hub.autoanvil;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoAnvilTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auto Anvil: the card is cheat build only, and the feature gates itself. */
public final class AutoAnvilModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Items", AutoAnvilTab::new);
        }
        ctx.config(AutoAnvilConfig::load);
        AutoAnvilFeature.register();
    }
}
