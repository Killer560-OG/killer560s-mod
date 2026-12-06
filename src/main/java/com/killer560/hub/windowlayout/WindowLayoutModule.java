package com.killer560.hub.windowlayout;

import com.killer560.hub.gui.tab.WindowLayoutTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.window.ConfineMouseConfig;
import com.killer560.hub.window.ConfineMouseFeature;
import com.killer560.hub.window.WindowModeConfig;
import com.killer560.hub.window.WindowModeFeature;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import com.killer560.hub.modules.ModuleContext;

/** Window's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class WindowLayoutModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.endAll(
                new String[]{"WindowModeFeature.tickApplyOnce"}, WindowModeFeature::tickApplyOnce));
        ConfineMouseFeature.register();
        ctx.config(WindowModeConfig::load);
        ctx.config(ConfineMouseConfig::load);
        ctx.derived(WindowModeFeature::applyConfigAfterReload);
        WindowLayoutFeature.register();
        ctx.config(WindowLayoutConfig::load);
        ctx.card("Misc", WindowLayoutTab::new);
        ctx.blurb("WindowLayoutTab", "Tiles Minecraft windows.");
        ctx.tooltip("open layout picker", "Opens a monitor preview; click a cell to move and resize this window into it.");
        ctx.tooltip("windows per monitor", "How many equal slots (1-9) the picker splits the monitor into.");
        ctx.tooltip("restore on launch", "Moves this window back into the last slot you picked when the game starts.");
        ctx.tooltip("full monitor borderless", "Puts the window in borderless fullscreen on the monitor when using Full Monitor.");
        ctx.tooltip("respect taskbar", "Keeps windows inside the monitor's work area so they do not cover the taskbar.");
    }
}
