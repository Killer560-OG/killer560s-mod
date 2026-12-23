package com.killer560.hub.livemap;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.chunkcache.ChunkCacheManager;
import com.killer560.hub.puzzlesolvers.BeamsSolverConfig;
import com.killer560.hub.puzzlesolvers.BlazeSolverConfig;
import com.killer560.hub.puzzlesolvers.BoulderSolverConfig;
import com.killer560.hub.puzzlesolvers.IceFillSolverConfig;
import com.killer560.hub.puzzlesolvers.IcePathSolverConfig;
import com.killer560.hub.puzzlesolvers.QuizSolverConfig;
import com.killer560.hub.puzzlesolvers.TeleportMazeSolverConfig;
import com.killer560.hub.puzzlesolvers.TicTacToeSolverConfig;
import com.killer560.hub.puzzlesolvers.WaterSolverConfig;
import com.killer560.hub.puzzlesolvers.WeirdosSolverConfig;
import com.killer560.hub.secretwaypoints.SecretWaypointsConfig;

/** The features' answers to the room scanner's hooks (dungeon library), from FeatureDungeonHooks. */
public final class MapHooks {

    private MapHooks() {
    }

    public static void install() {
        LiveMapFeature.onReset = () -> {
            MapPainter.forgetMimics();
            com.killer560.hub.partydata.PartyDataFeature.resetRun();
        };
        LiveMapFeature.dungeonTick = MapPainter::onMimicKillTick;
        LiveMapFeature.everyTick = MiniBossMapMarker::tick;
        LiveMapReads.teammatesFrom = client -> {
            java.util.List<LiveMapReads.Mate> out = new java.util.ArrayList<>();
            for (InteractiveMapFeature.MapPlayer p : InteractiveMapFeature.playersCached(client)) {
                if (!p.self()) {
                    out.add(new LiveMapReads.Mate(p.name(), p.worldX(), p.worldZ()));
                }
            }
            return out;
        };
        if (com.killer560.hub.modules.Modules.installed("doorhelpers")) LiveMapFeature.realBlock = com.killer560.hub.doorhelpers.ClearWitherDoors::real;
        // The world scan runs whenever any of these needs the rooms; the HUD draws only with Live Map on.
        LiveMapFeature.addScanConsumer("LiveMap", () -> LiveMapConfig.getInstance().isEnabled());
        LiveMapFeature.addScanConsumer("WitherDoors", () -> com.killer560.hub.modules.Modules.installed("witherdoors")
                && com.killer560.hub.witherdoors.WitherDoorsConfig.getInstance().isEnabled());
        LiveMapFeature.addScanConsumer("PredictiveRooms", () -> com.killer560.hub.livemap.predict.PredictiveRoomsConfig.getInstance().isAnyOn());
        LiveMapFeature.addScanConsumer("SecretWaypoints", () -> SecretWaypointsConfig.getInstance().isEnabled() || SecretWaypointsConfig.getInstance().isCommunityRoutes());
        if (com.killer560.hub.modules.Modules.installed("puzzlesolvers")) {
            LiveMapFeature.addScanConsumer("Boulder", () -> BoulderSolverConfig.getInstance().isEnabled());
            LiveMapFeature.addScanConsumer("Quiz", () -> QuizSolverConfig.getInstance().isEnabled());
            LiveMapFeature.addScanConsumer("IceFill", () -> IceFillSolverConfig.getInstance().isEnabled());
            LiveMapFeature.addScanConsumer("TicTacToe", () -> TicTacToeSolverConfig.getInstance().isEnabled());
            LiveMapFeature.addScanConsumer("TeleportMaze", () -> TeleportMazeSolverConfig.getInstance().isEnabled());
            LiveMapFeature.addScanConsumer("IcePath", () -> IcePathSolverConfig.getInstance().isEnabled());
            LiveMapFeature.addScanConsumer("Weirdos", () -> WeirdosSolverConfig.getInstance().isEnabled());
            LiveMapFeature.addScanConsumer("Water", () -> WaterSolverConfig.getInstance().isEnabled());
            LiveMapFeature.addScanConsumer("Beams", () -> BeamsSolverConfig.getInstance().isEnabled());
            LiveMapFeature.addScanConsumer("Blaze", () -> BlazeSolverConfig.getInstance().isEnabled());
        }
        LiveMapFeature.addScanConsumer("InteractiveMap", () -> LiveMapConfig.getInstance().isInteractiveMapEnabled());
        if (BuildVariant.CHEAT_FEATURES_ENABLED && InteractiveMapFeature.ENGINE) {
            // The insta-clear recorder reads room states off the dungeon map, which is only sampled while scanning.
            LiveMapFeature.addScanConsumer("InstaClear", com.killer560.hub.autosecret.InstaClearTracker::wantsMapScan);
        }
        ChunkCacheManager.mapKeepsChunksRaw = () -> LiveMapConfig.getInstance().isKeepChunksLoadedRaw()
                && LiveMapConfig.getInstance().isInteractiveMapEnabledRaw();
        ChunkCacheManager.mapKeepsChunks = () -> LiveMapConfig.getInstance().isKeepChunksLoaded();
    }
}
