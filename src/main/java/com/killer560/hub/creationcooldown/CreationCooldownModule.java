package com.killer560.hub.creationcooldown;

import com.killer560.hub.gui.tab.CreationCooldownTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Creation Cooldown. */
public final class CreationCooldownModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", CreationCooldownTab::new);
        ctx.config(CreationCooldownConfig::load);
        CreationCooldownFeature.register();
        HudElementRegistry.register(CreationCooldownFeature.HUD);
    }
}
