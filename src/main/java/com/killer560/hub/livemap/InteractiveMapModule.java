package com.killer560.hub.livemap;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.InteractiveMapTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Interactive Map: its card. The warp engine (lib-auto) requires the map, so the map's module cannot bring it; this one does. */
public final class InteractiveMapModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", InteractiveMapTab::new);
        }
    }
}
