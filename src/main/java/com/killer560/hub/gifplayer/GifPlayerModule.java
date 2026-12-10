package com.killer560.hub.gifplayer;

import com.killer560.hub.gui.tab.GifPlayerTab;
import com.killer560.hub.hud.GuiOverlays;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** GIF Player. Its decoder and texture upload are core: other features show pictures with them. */
public final class GifPlayerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("HUD", GifPlayerTab::new);
        ctx.config(GifPlayerConfig::load);
        ctx.derived(GifPlayerFeature::reload);
        GifPlayerFeature.register();
        GuiOverlays.overlay("gif_player", GifPlayerFeature::renderOverlay);
    }
}
