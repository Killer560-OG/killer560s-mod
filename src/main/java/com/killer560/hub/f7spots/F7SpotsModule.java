package com.killer560.hub.f7spots;

import com.killer560.hub.gui.tab.F7SpotsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** F7 Spots. */
public final class F7SpotsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", F7SpotsTab::new);
        ctx.config(F7SpotsConfig::load);
        com.killer560.hub.f7spots.F7SpotsFeature.register();
    }
}
