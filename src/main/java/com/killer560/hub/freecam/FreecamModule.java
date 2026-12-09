package com.killer560.hub.freecam;

import com.killer560.hub.gui.tab.FreecamTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Freecam's registration point: its feature, config reload, menu card and texts. */
public final class FreecamModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("freecam", "interface/freecam");
        FreecamFeature.register();
        ctx.config(FreecamConfig::load);
        ctx.card("Misc", FreecamTab::new);
        ctx.blurb("FreecamTab", "Fly a camera around while your character stands still.");
        ctx.searchAlias("free cam", "freecam");
        ctx.searchAlias("free camera", "freecam");
        ctx.searchAlias("detached camera", "freecam");
        ctx.searchAlias("spectator camera", "freecam");
        ctx.tooltip("freecam", "Detaches the camera: the movement keys and the mouse fly it around while your character stands still. Nothing about your real position or look changes, and attacks and item use are blocked while it is on.");
        ctx.tooltip("speed", "How fast the Freecam camera flies, in blocks per second. Drag the slider.");
        ctx.tooltip("pass through blocks", "On: the camera flies through blocks. Off: it stops at them.");
        ctx.tooltip("start at player", "On: Freecam always starts at your eyes. Off: it starts again where you left it.");
    }
}
