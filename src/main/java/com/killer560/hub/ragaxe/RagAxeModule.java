package com.killer560.hub.ragaxe;

import com.killer560.hub.gui.tab.RagAxeTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Rag Axe timer and prompts. */
public final class RagAxeModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", RagAxeTab::new);
        ctx.config(RagAxeConfig::load);
        com.killer560.hub.ragaxe.RagAxeFeature.register();
        com.killer560.hub.ragaxe.RagAxeFeature.hudElements().forEach(HudElementRegistry::register);
    }
}
