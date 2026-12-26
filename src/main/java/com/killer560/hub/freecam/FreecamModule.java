package com.killer560.hub.freecam;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.FreecamTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Freecam's registration point (cheat build only; the legit jar leaves the whole module out): its feature, config reload, menu card and texts. */
public final class FreecamModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("freecam", "interface/freecam");
        ctx.config(FreecamConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            FreecamFeature.register();
            ctx.card("Misc", FreecamTab::new);
        }
        ctx.blurb("FreecamTab", "Fly a camera around freely.");
        ctx.searchAlias("free cam", "freecam");
        ctx.searchAlias("free camera", "freecam");
        ctx.searchAlias("detached camera", "freecam");
        ctx.searchAlias("spectator camera", "freecam");
        ctx.tooltip("freecam", "Detaches the camera: the movement keys and the mouse fly it around while your character stands still. Nothing about your real position or look changes, and attacks and item use are blocked while it is on.");
        ctx.tooltip("freecam/speed", "How fast the Freecam camera flies, 1 to 100. 25 is vanilla spectator speed (10.9 blocks per second), 100 is 43.6.");
        ctx.tooltip("smooth freecam", "On: the camera glides to a stop. Off: it stops as soon as you let go of the keys.");
        ctx.tooltip("pass through blocks", "On: the camera flies through blocks. Off: it stops at them.");
        ctx.tooltip("start at player", "On: Freecam always starts at your eyes. Off: it starts again where you left it.");
        ctx.tooltip("scroll changes speed", "On: while Freecam flies and no screen is open, the mouse wheel raises and lowers its speed instead of changing your hotbar slot.");
    }
}
