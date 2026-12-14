package com.killer560.hub.loadoutkeybinds;

import com.killer560.hub.gui.tab.LoadoutKeybindsTab;
import com.killer560.hub.gui.tab.WardrobeKeybindsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Loadout Keybinds and Wardrobe Keybinds. */
public final class LoadoutKeybindsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", LoadoutKeybindsTab::new);
        ctx.config(com.killer560.hub.loadoutkeybinds.LoadoutKeybindsConfig::load);
        ctx.card("Items", WardrobeKeybindsTab::new);
        ctx.config(com.killer560.hub.loadoutkeybinds.WardrobeKeybindsConfig::load);
        LoadoutKeybindsFeature.register();
    }
}
