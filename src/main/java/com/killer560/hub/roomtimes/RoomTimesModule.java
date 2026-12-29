package com.killer560.hub.roomtimes;

import com.killer560.hub.gui.tab.RoomTimesTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Room Times. */
public final class RoomTimesModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", RoomTimesTab::new);
        ctx.config(RoomTimesConfig::load);
        HudElementRegistry.register(new RoomTimesHud());
        RoomTimesFeature.register();
    }
}
