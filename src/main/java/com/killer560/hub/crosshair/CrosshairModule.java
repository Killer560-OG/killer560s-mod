package com.killer560.hub.crosshair;

import com.killer560.hub.gui.tab.CrosshairTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Custom Crosshair's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class CrosshairModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        // Custom Crosshair wraps vanilla's crosshair HUD layer (no Gui mixin, so nothing to break on 26.2).
        CustomCrosshairFeature.register();
        ctx.config(CustomCrosshairConfig::load);
        ctx.card("HUD", CrosshairTab::new);
        ctx.blurb("CrosshairTab", "Design your own crosshair.");
        ctx.tooltip("custom crosshair", "Replaces the vanilla crosshair with one you design here, with a live preview (both builds).");
    }
}
