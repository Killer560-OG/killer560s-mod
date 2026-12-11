package com.killer560.hub.melody;

import com.killer560.hub.gui.tab.TeamMelodyTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Team Melody. */
public final class MelodyModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", TeamMelodyTab::new);
        ctx.config(MelodyHudConfig::load);
        MelodyTrackerFeature.register();
    }
}
