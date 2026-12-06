package com.killer560.hub.zoom;

import com.killer560.hub.gui.tab.ZoomTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Zoom's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class ZoomModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ZoomFeature.register();
        ctx.config(ZoomConfig::load);
        ctx.card("Misc", ZoomTab::new);
        ctx.blurb("ZoomTab", "Hold a key to zoom in.");
        ctx.tooltip("smooth glide", "While the zoom key is held, the view keeps gliding after you stop moving the mouse and slowly slows to a stop, like the cinematic camera. Good for lining up an exact angle. Letting go of zoom ends it at once.");
        ctx.tooltip("scroll while zoomed", "While zoomed, the mouse wheel changes the zoom level.");
        ctx.tooltip("zoom style", "How the zoom eases in and out: Smooth or Instant. Left click goes to the next, right click back.");
        ctx.tooltip("scroll step", "How much each mouse wheel step changes the zoom.");
        ctx.tooltip("zoom level", "How far the view zooms in while the zoom key is held. Drag the slider.");
        ctx.tooltip("zoom key", "The key you hold to zoom. Click, then press the key. Backspace clears it.");
    }
}
