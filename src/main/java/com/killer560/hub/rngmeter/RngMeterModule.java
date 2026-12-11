package com.killer560.hub.rngmeter;

import com.killer560.hub.gui.tab.RngMeterTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** RNG Meter ranking and profit lines. */
public final class RngMeterModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", RngMeterTab::new);
        MagicFindTracker.register();
        RngMeterOverlay.register();
    }
}
