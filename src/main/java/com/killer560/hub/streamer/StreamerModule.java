package com.killer560.hub.streamer;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Streamer Mode; its Home card stays in LegacyMenu behind an installed check. */
public final class StreamerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            StreamerCommands.register();
        }
        ctx.config(StreamerMode::reload);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.homeCard(110, com.killer560.hub.gui.tab.StreamerModeTab::new);
        }
    }
}
