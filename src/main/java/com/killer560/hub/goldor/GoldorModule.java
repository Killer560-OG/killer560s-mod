package com.killer560.hub.goldor;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.GoldorTriggerbotTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Goldor Triggerbot. */
public final class GoldorModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        GoldorTriggerbotFeature.register();
        ctx.config(GoldorTriggerbotConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", GoldorTriggerbotTab::new);
        }
    }
}
