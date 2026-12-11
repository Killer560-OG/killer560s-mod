package com.killer560.hub.maxor;

import com.killer560.hub.gui.tab.MaxorAggroSphereTab;
import com.killer560.hub.gui.tab.MaxorTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Maxor's Crystals and Maxor Aggro Sphere. */
public final class MaxorModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", MaxorTab::new);
        ctx.card("Dungeons", MaxorAggroSphereTab::new);
        ctx.config(MaxorConfig::load);
        com.killer560.hub.maxor.MaxorCrystalsFeature.register();
        com.killer560.hub.maxor.MaxorAggroSphere.register();
        HudElementRegistry.register(com.killer560.hub.maxor.MaxorCrystalsFeature.HUD);
    }
}
