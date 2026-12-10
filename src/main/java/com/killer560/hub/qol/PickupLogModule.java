package com.killer560.hub.qol;

import com.killer560.hub.gui.tab.PickupLogTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Item Pickup Log. */
public final class PickupLogModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("HUD", PickupLogTab::new);
        ctx.config(PickupLogConfig::load);
        PickupLogFeature.register();
        HudElementRegistry.register(PickupLogFeature.HUD);
    }
}
