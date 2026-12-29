package com.killer560.hub.doorhelpers;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.ClearWitherDoorsTab;
import com.killer560.hub.gui.tab.DoorHelpersTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Door Helpers and Clear Wither Doors. */
public final class DoorHelpersModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        DoorHelpersFeature.register();
        com.killer560.hub.util.AfterStartup.loadPackage("doorhelpers");
        ctx.config(DoorHelpersConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", DoorHelpersTab::new);
            ctx.card("Dungeons", ClearWitherDoorsTab::new);
        }
    }
}
