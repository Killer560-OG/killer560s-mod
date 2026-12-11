package com.killer560.hub.petwheel;

import com.killer560.hub.gui.tab.PetWheelTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Pet Wheel. */
public final class PetWheelModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", PetWheelTab::new);
        ctx.config(PetWheelConfig::load);
        PetWheelFeature.register();
    }
}
