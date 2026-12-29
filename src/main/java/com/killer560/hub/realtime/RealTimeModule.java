package com.killer560.hub.realtime;

import com.killer560.hub.gui.tab.RealTimeTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Real Time's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class RealTimeModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        HudElementRegistry.register(RealTimeFeature.RealTimeHudElement.INSTANCE);
        ctx.config(RealTimeConfig::load);
        com.killer560.hub.util.AfterStartup.background(RealTimeFeature::warmUp);
        ctx.card("HUD", RealTimeTab::new);
        ctx.blurb("RealTimeTab", "A HUD clock of real time.");
        ctx.tooltip("search zones", "Type part of a zone or city name to jump to the best match.");
        ctx.tooltip("time zone", "Uses your computer's time zone, or pick a custom one below.");
        ctx.tooltip("show seconds", "Adds seconds to the clock.");
        ctx.tooltip("zone", "The time zone the clock shows.");
        ctx.tooltip("real time", "Shows a HUD clock with your real-world time.");
        ctx.tooltip("zone abbreviation", "Adds the short time zone name after the time, such as EDT or CET.");
    }
}
