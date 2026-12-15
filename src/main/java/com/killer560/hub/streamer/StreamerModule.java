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
            if (com.killer560.hub.util.StreamSafeOverlay.SUPPORTED) {
                ctx.homeCard(112, com.killer560.hub.gui.tab.StreamSafeTab::new);
            }
            com.killer560.hub.util.StreamSafeOverlay.allSwitch = StreamerMode::streamSafeAll;
            com.killer560.hub.util.StreamSafeOverlay.onlySwitch = StreamerMode::streamSafeOnly;
            com.killer560.hub.util.StreamSafeOverlay.nameSwitch = StreamerMode::streamSafeFeature;
            com.killer560.hub.util.StreamSafeOverlay.setNameSwitch = StreamerMode::setStreamSafeFeature;
        }
    }
}
