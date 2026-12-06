package com.killer560.hub.armourdye;

import com.killer560.hub.gui.tab.CustomItemsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class ArmourDyeModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("armourdye", "interface/armourdye");
        ctx.menuFile();
        ctx.searchCommand("customitems", "CustomItemsTab");
        ctx.card("Cosmetics", CustomItemsTab::new);
        ctx.config(ArmourDyeConfig::load);
        ArmourDyeFeature.register();
    }
}
