package com.killer560.hub.endernodes;

import com.killer560.hub.gui.tab.EnderNodesTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Ender Nodes. */
public final class EnderNodesModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", EnderNodesTab::new);
        EnderNodes.register();
    }
}
