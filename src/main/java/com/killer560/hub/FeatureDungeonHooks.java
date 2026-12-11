package com.killer560.hub;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.dungeonclass.ClassOverrides;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.util.CachedChunks;

/** Sets the dungeon library's hooks from the features that answer them (docs/MODULES.md, "Dungeon library"). */
public final class FeatureDungeonHooks {

    private FeatureDungeonHooks() {
    }

    static void install() {
        if (com.killer560.hub.modules.Modules.installed("livemap")) {
            DungeonModel.install(new com.killer560.hub.livemap.LiveMapRooms());
            com.killer560.hub.livemap.MapHooks.install();
        }
        FeatureSimHost.install();
        com.killer560.hub.secrets.DungeonState.simActive(com.killer560.hub.dungeon.SimHooks::isActive);
        if (com.killer560.hub.modules.Modules.installed("leapmenu")) {
            ClassOverrides.install(new com.killer560.hub.leapmenu.LeapPartyStore());
        }
        CachedChunks.install((level, pos) -> com.killer560.hub.chunkcache.ChunkCacheManager.isLoadedOrCached(level, pos));
    }
}
