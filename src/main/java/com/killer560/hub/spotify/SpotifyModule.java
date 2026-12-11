package com.killer560.hub.spotify;

import com.killer560.hub.gui.tab.SpotifyTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Spotify: lyrics in chat, the controls, the HUD and the F5 song tag. */
public final class SpotifyModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Chat", SpotifyTab::new);
        ctx.config(com.killer560.hub.spotify.SongShareConfig::load);
        ctx.config(com.killer560.hub.spotify.SpotifyHudConfig::load);
        ctx.config(com.killer560.hub.spotify.SpotifyControlsConfig::load);
        SpotifyLyricsFeature.init();
        SongShare.register();
        SpotifyControls.register();
        SpotifyHudControls.register();
        HudElementRegistry.register(SpotifyHud.INSTANCE);
    }
}
