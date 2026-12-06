package com.killer560.hub.darkmode;

import com.killer560.hub.gui.tab.DarkModeTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Dark Mode's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class DarkModeModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.config(DarkModeConfig::load);
        ctx.card("Misc", DarkModeTab::new);
        ctx.blurb("DarkModeTab", "Darkens the screen with a black tint.");
        ctx.tooltip("dark mode", "Darkens literally everything with one black tint drawn last: the world, HUD, chat, inventory, every menu and container, the title screen and this mod's screens, all at the same level.");
    }
}
