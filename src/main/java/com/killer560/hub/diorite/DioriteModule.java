package com.killer560.hub.diorite;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.DioriteGlassTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Diorite Glass. */
public final class DioriteModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        DioriteGlassFeature.register();
        ctx.config(DioriteGlassConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", DioriteGlassTab::new);
        }
    }
}
