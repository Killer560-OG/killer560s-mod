package com.killer560.hub.simonsays;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoSimonSaysTab;
import com.killer560.hub.gui.tab.SimonSaysTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Simon Says solver, and its auto on the cheat build. */
public final class SimonSaysModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", SimonSaysTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoSimonSaysTab::new);
        }
        ctx.config(SimonSaysConfig::load);
        SimonSaysFeature.register();
        HudElementRegistry.register(new SimonSaysFeature.PartyProgressHudElement());
    }
}
