package com.killer560.hub.arrowpoison;

import com.killer560.hub.gui.tab.ArrowPoisonTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Arrow Poison. */
public final class ArrowPoisonModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.path("arrowpoison", "skyblock/arrowpoison");
        ctx.card("HUD", ArrowPoisonTab::new);
        for (String typed : new String[]{"twilight arrow poison", "toxic arrow poison", "poison count", "poison warning"}) {
            ctx.searchAlias(typed, "arrow poison");
        }
        ArrowPoison.register();
    }
}
