package com.killer560.hub.chunkcache;

import com.killer560.hub.gui.tab.ChunkCacheTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Chunk Cache: the card and its start. The cache is in lib-dungeon. */
public final class ChunkCacheModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", ChunkCacheTab::new);
        ctx.config(ChunkCacheConfig::load);
        com.killer560.hub.chunkcache.ChunkCacheManager.register();
    }
}
