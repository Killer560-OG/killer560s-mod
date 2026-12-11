package com.killer560.hub.dungeonqueue;

import com.killer560.hub.gui.tab.DungeonQueueTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.partyfinder.PartyFinderOverlay;
import com.killer560.hub.partyfinder.PartyFinderOverlayConfig;

/** Dungeon Queue and the Party Finder overlay on its card. */
public final class DungeonQueueModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", DungeonQueueTab::new);
        ctx.config(DungeonQueueConfig::load);
        ctx.config(PartyFinderOverlayConfig::load);
        DungeonQueueFeature.register();
        PartyFinderOverlay.register();
    }
}
