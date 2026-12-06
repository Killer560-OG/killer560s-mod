package com.killer560.hub.heldoutline;

import com.killer560.hub.gui.tab.HeldOutlineTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class HeldOutlineModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("heldoutline", "interface/heldoutline");
        ctx.menuFile();
        ctx.card("Cosmetics", HeldOutlineTab::new);
        ctx.config(HeldOutlineConfig::load);
    }
}
