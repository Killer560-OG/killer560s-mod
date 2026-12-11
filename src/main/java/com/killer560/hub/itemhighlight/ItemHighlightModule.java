package com.killer560.hub.itemhighlight;

import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Dungeon Item Highlighter, registered at its old place in the boot (ModBoot). */
public final class ItemHighlightModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.card("Dungeons", com.killer560.hub.gui.tab.DungeonItemHighlighterTab::new);
    }
}
