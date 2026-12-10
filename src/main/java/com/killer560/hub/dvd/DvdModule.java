package com.killer560.hub.dvd;

import com.killer560.hub.gui.tab.DvdTab;
import com.killer560.hub.hud.GuiOverlays;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** DVD boxes. */
public final class DvdModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("HUD", DvdTab::new);
        ctx.config(DvdConfig::load);
        ctx.derived(DvdFeature::reloadFromConfig);
        DvdFeature.register();
        GuiOverlays.overlay("dvd", DvdFeature::renderOverlay);
    }
}
