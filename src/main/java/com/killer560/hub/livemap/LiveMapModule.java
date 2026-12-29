package com.killer560.hub.livemap;

import com.killer560.hub.gui.tab.LiveMapTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Dungeon Map: the map on the HUD and its color scheme editor. The scanner is in lib-dungeon. */
public final class LiveMapModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        // The always-on map logger: skulls in each dungeon room, for checking captures against (dev builds only).
        com.killer560.hub.maplog.MapLogger.register();
        com.killer560.hub.livemap.InteractiveMapFeature.register();
        com.killer560.hub.livemap.predict.RoomPredictor.register();
        MapShareCollector.register();
        ctx.menuFile();
        com.killer560.hub.util.StreamSafeOverlay.feature("Funny Map",
                com.killer560.hub.util.StreamSafeOverlay.Category.HUD, () -> LiveMapConfig.getInstance().isStreamSafeRaw(),
                v -> { LiveMapConfig.getInstance().setStreamSafe(v); LiveMapConfig.getInstance().save(); });
        ctx.card("Dungeons", LiveMapTab::new);
        HudElementRegistry.register(new LiveMapHudElement());
        // The first map of a session took 10 to 37 ms to draw.
        com.killer560.hub.util.AfterStartup.load(() -> java.util.List.of(MapPainter.class, MapDrawCache.class, MapMarks.class,
                MapThemes.class, MapHeads.class, PredictedRoomsPainter.class, MiniBossMapMarker.class, DoorPredictor.class));
        com.killer560.hub.util.AfterStartup.loadPackage("livemap.predict");
    }
}
