package com.killer560.hub.kitcheck;

import com.killer560.hub.gui.tab.KitCheckTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Kit Check. */
public final class KitCheckModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", KitCheckTab::new);
        ctx.config(KitCheckConfig::load);
        KitCheckFeature.register();
    }
}
