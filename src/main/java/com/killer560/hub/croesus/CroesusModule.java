package com.killer560.hub.croesus;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoCroesusTab;
import com.killer560.hub.gui.tab.CroesusTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Croesus and Auto Croesus. */
public final class CroesusModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ChestProfitFeature.register();
        AutoCroesusFeature.register();
        CroesusExtras.register();
        HudElementRegistry.register(new CroesusExtras.ChestCountHudElement());
        CroesusCommands.register();
        ctx.config(CroesusConfig::load);
        ctx.card("Dungeons", CroesusTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoCroesusTab::new);
        }
    }
}
