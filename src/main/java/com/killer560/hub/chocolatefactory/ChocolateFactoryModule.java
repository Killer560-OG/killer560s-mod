package com.killer560.hub.chocolatefactory;

import com.killer560.hub.gui.tab.ChocolateFactoryTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Chocolate Factory helper and the Hoppity eggs. */
public final class ChocolateFactoryModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", ChocolateFactoryTab::new);
        ctx.config(ChocolateFactoryConfig::load);
        ChocolateFactoryHelper.register();
    }
}
