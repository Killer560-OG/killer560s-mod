package com.killer560.hub.etherwarpoverlay;

import com.killer560.hub.gui.tab.EtherwarpOverlayTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** The Etherwarp Overlay card and its crosshair mixin; the overlay's ray math and settings are lib-movement's. */
public final class EtherwarpOverlayModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", EtherwarpOverlayTab::new);
        ctx.config(EtherwarpOverlayConfig::load);
        EtherwarpOverlayFeature.register();
    }
}
