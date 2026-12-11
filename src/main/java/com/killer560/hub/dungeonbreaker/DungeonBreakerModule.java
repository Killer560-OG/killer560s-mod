package com.killer560.hub.dungeonbreaker;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.DungeonBreakerTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Dungeon Breaker. */
public final class DungeonBreakerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", DungeonBreakerTab::new);
        }
    }
}
