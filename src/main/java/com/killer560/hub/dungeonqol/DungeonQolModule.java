package com.killer560.hub.dungeonqol;

import com.killer560.hub.gui.tab.IcedMobsTab;
import com.killer560.hub.gui.tab.ItemQualityTab;
import com.killer560.hub.gui.tab.RoomNameTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Current Room Name, Item Quality and Iced Mob Boxes (one settings file). */
public final class DungeonQolModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", RoomNameTab::new);
        ctx.card("Dungeons", ItemQualityTab::new);
        ctx.card("Dungeons", IcedMobsTab::new);
        ctx.config(DungeonQolConfig::load);
        IcedMobsFeature.register();
        RoomNameHud.register();
        HudElementRegistry.register(RoomNameHud.HUD);
    }
}
