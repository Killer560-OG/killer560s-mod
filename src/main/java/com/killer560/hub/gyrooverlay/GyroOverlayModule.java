package com.killer560.hub.gyrooverlay;

import com.killer560.hub.gui.tab.GyroOverlayTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Gyrokinetic Wand Overlay. */
public final class GyroOverlayModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", GyroOverlayTab::new);
        ctx.config(GyroOverlayConfig::load);
        GyroOverlayFeature.register();
    }
}
