package com.killer560.hub.bosshealth;

import com.killer560.hub.gui.tab.BossHealthTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Boss Health HUD. */
public final class BossHealthModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", BossHealthTab::new);
        ctx.config(BossHealthConfig::load);
        com.killer560.hub.bosshealth.BossHealthFeature.register();
        HudElementRegistry.register(com.killer560.hub.bosshealth.BossHealthFeature.HUD);
    }
}
