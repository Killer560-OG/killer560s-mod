package com.killer560.hub.milestone;

import com.killer560.hub.gui.tab.MilestoneTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Milestone Display. */
public final class MilestoneModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", MilestoneTab::new);
        ctx.config(MilestoneConfig::load);
        MilestoneFeature.register();
        HudElementRegistry.register(MilestoneFeature.HUD);
    }
}
