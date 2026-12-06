package com.killer560.hub.shorts;

import com.killer560.hub.gui.tab.ShortsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Video Browser's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class ShortsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ShortsFeature.register();
        ctx.config(ShortsConfig::load);
        ctx.card("Misc", ShortsTab::new);
        ctx.blurb("ShortsTab", "Shorts in a window.");
        ctx.tooltip("show/hide", "Keybind that shows or hides the Shorts window.");
        ctx.tooltip("close browser", "Closes the Shorts browser window.");
        ctx.tooltip("relaunch browser", "Closes and restarts the Shorts browser window.");
        ctx.tooltip("pause when hidden", "Pauses the video whenever the Shorts window is hidden.");
        ctx.tooltip("launch browser", "Starts the Shorts browser window.");
        ctx.tooltip("hide unfocused", "Hides the Shorts window while Minecraft isn't focused.");
    }
}
