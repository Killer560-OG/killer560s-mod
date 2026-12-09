package com.killer560.hub;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.dungeonclass.ClassOverrides;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.util.CachedChunks;
import com.killer560.hub.witherdragons.P5State;
import com.killer560.hub.witherdragons.WitherDragon;

/** Sets the dungeon library's hooks from the features that answer them (docs/MODULES.md, "Dungeon library"). */
final class LegacyDungeonHooks {

    private LegacyDungeonHooks() {
    }

    static void install() {
        DungeonModel.install(new com.killer560.hub.livemap.LiveMapRooms());
        com.killer560.hub.livemap.MapHooks.install();
        com.killer560.hub.dungeon.SimHost.install(new LegacySimHost());
        com.killer560.hub.secrets.DungeonState.simActive(com.killer560.hub.dungeon.SimHooks::isActive);
        ClassOverrides.install(new com.killer560.hub.leapmenu.LeapPartyStore());
        CachedChunks.install((level, pos) -> com.killer560.hub.chunkcache.ChunkCacheManager.isLoadedOrCached(level, pos));
        P5State.classOverride(() -> com.killer560.hub.witherdragons.WitherDragonsConfig.getInstance().getClassOverride().clazz);
        WitherDragon.typeNames(() -> com.killer560.hub.witherdragons.WitherDragonsConfig.getInstance().getNameStyle()
                == com.killer560.hub.witherdragons.WitherDragonsConfig.NameStyle.TYPE);
    }
}
