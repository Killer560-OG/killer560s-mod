package com.killer560.hub.dungeonalerts;

import com.killer560.hub.gui.tab.SpringBootsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Spring Boots Overlay. Dungeon Alerts drives it (tick, sound, render) and keeps its settings. */
public final class SpringBootsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("HUD", SpringBootsTab::new);
    }
}
