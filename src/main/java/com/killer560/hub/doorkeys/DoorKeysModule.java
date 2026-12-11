package com.killer560.hub.doorkeys;

import com.killer560.hub.gui.tab.DoorKeysTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Door Keys. */
public final class DoorKeysModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", DoorKeysTab::new);
        ctx.config(DoorKeysConfig::load);
        DoorKeysFeature.register();
    }
}
