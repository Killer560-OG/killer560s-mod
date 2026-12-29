package com.killer560.hub.thorn;

import com.killer560.hub.gui.tab.ThornTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Thorn (F4/M4). */
public final class ThornModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", ThornTab::new);
        ctx.config(ThornConfig::load);
        com.killer560.hub.thorn.ThornFeature.register();
        com.killer560.hub.util.GlowHooks.thornGlow = e -> ThornEspFeature.shouldGlow(e);
        com.killer560.hub.util.GlowHooks.thornColor = e -> ThornEspFeature.glowColor(e);
        HudElementRegistry.register(com.killer560.hub.thorn.ThornFeature.HUD);
    }
}
