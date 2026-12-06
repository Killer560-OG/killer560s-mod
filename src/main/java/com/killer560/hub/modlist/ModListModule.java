package com.killer560.hub.modlist;

import com.killer560.hub.gui.tab.ModsScreenTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Mods Screen's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class ModListModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.config(ModListConfig::load);
        ctx.card("Misc", ModsScreenTab::new);
        ctx.tooltip("open mods screen", "Opens the Mods screen: every mod you have loaded, searchable, with Configure and links.");
    }
}
