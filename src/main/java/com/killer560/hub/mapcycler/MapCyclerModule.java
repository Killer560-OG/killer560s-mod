package com.killer560.hub.mapcycler;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.ModuleKeybinds;
import com.killer560.hub.gui.tab.MapCyclerTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Map Cycler: its feature, run key, config reload, menu card and texts. */
public final class MapCyclerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            MapCyclerFeature.register();
            ctx.keybindExtra(ModuleKeybinds.MAP_CYCLER_RUN_ID, "Map Cycler", "Cycle Keybind", MapCyclerFeature::isRunning,
                    MapCyclerFeature::setRunning, () -> { });
            ctx.searchCommand("roomcycle", "MapCyclerTab");
        }
        ctx.config(MapCyclerConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", MapCyclerTab::new);
        }
        ctx.blurb("MapCyclerTab", "Re-rolls long maps.");
        ctx.tooltip("map cycler", "Re-rolls the dungeon (/joininstance, as its creator) until Blood is at most Max Rooms Before Blood rooms from the Entrance, then stops with a sound. It works only in the Entrance room before the run starts, and stops for good once the run starts. Start or stop it with /roomcycle or Cycle Keybind (cheat build only).");
        ctx.tooltip("map cycler/max rooms before blood", "Keep a map once the rooms you must open to reach Blood are at most this: the rooms on the door path from the Entrance to Blood, not counting the Entrance, the Fairy or Blood (a 2x2 or L room is one room). While part of the map is unseen, a map is kept when what it shows proves Blood can be no farther than this; a map not proven within this by the end of the creation cooldown is re-rolled 1 s after it ends, unless Keep Chance keeps it (F7).");
        ctx.tooltip("map cycler/keep chance (f7)", "An F7 map not proven within Max Rooms Before Blood by the end of the creation cooldown is kept when it is at least this likely to be within it, else re-rolled. The chance comes from 454 real F7 floors: how many rooms before Blood each had, by the wither and blood doors the map showed before the start, kept to what this map proves. On those floors at 90% and a limit of 5, about 1 kept map in 11 turned out longer. 100% keeps only proven maps. Other floors have too few floors for an estimate yet: there an unproven map is always re-rolled.");
        ctx.tooltip("map cycler/max re-rolls", "Stops after this many re-rolls without a map. Right end = no limit: keeps going until one is found or you stop it.");
        ctx.tooltip("map cycler/cycle keybind", "A key that starts or stops cycling, like /roomcycle.");
    }
}
