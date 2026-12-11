package com.killer560.hub.mobesp;

import com.killer560.hub.gui.tab.MobEspTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Dungeon ESP: starred mob, blood mob and miniboss highlights, and ghost mobs. */
public final class MobEspModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", MobEspTab::new);
        ctx.config(MobEspConfig::load);
        MobEspFeature.register();
    }
}
