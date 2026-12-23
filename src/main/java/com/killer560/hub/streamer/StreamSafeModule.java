package com.killer560.hub.streamer;

import com.killer560.hub.gui.tab.StreamSafeTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.util.StreamSafeOverlay;

/** Stream Safe: its Home card and its switches, which are saved with Streamer Mode's. */
public final class StreamSafeModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        if (StreamSafeOverlay.SUPPORTED) {
            ctx.homeCard(112, StreamSafeTab::new);
            StreamSafeOverlay.allSwitch = StreamerMode::streamSafeAll;
            StreamSafeOverlay.onlySwitch = StreamerMode::streamSafeOnly;
            StreamSafeOverlay.nameSwitch = StreamerMode::streamSafeFeature;
            StreamSafeOverlay.setNameSwitch = StreamerMode::setStreamSafeFeature;
        }
    }
}
