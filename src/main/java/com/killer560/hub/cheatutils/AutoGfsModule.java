package com.killer560.hub.cheatutils;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoGfsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auto GFS: its ticks (inside the Cheat Utils group's), menu card and texts. */
public final class AutoGfsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        CheatUtilsGroup.join(null, AutoGfsFeature::tick, AutoGfsFeature::onChat);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Items", AutoGfsTab::new);
        }
        ctx.blurb("AutoGfsTab", "Refills dungeon items from sacks.");
        ctx.tooltip("auto gfs", "Runs /gfs to refill dungeon items from your sacks when you run low, asking only for what tops the stack off (cheat build only).");
        ctx.tooltip("auto gfs/dungeons & kuudra only", "Only sends /gfs in Catacombs dungeons or Kuudra fights.");
    }
}
