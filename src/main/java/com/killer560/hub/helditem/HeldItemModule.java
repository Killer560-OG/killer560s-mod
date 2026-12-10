package com.killer560.hub.helditem;

import com.killer560.hub.gui.tab.HeldItemTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class HeldItemModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("helditem", "interface/helditem");
        ctx.menuFile();
        ctx.card("Cosmetics", HeldItemTab::new);
        ctx.config(HeldItemConfig::load);
    }
}
