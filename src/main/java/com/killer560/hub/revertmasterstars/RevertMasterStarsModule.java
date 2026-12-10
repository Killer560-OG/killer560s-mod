package com.killer560.hub.revertmasterstars;

import com.killer560.hub.gui.tab.RevertMasterStarsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Revert Master Stars. */
public final class RevertMasterStarsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", RevertMasterStarsTab::new);
        ctx.config(RevertMasterStarsConfig::load);
    }
}
