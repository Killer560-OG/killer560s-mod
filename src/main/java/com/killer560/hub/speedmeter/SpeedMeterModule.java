package com.killer560.hub.speedmeter;

import com.killer560.hub.gui.tab.SpeedMeterTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Speed Meter's registration point: its tick reader, HUD element, config reload, menu card and texts. */
public final class SpeedMeterModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("speedmeter", "interface/speedmeter");
        SpeedMeterFeature.register();
        HudElementRegistry.register(SpeedMeterFeature.Element.INSTANCE);
        ctx.config(SpeedMeterConfig::load);
        ctx.card("HUD", SpeedMeterTab::new);
        ctx.blurb("SpeedMeterTab", "Your speed in blocks per second.");
        ctx.searchAlias("speed", "speed meter");
        ctx.searchAlias("blocks per second", "speed meter");
        ctx.searchAlias("airtime", "speed meter");
        ctx.tooltip("speed meter", "Shows how fast you move sideways, in blocks per second, read from your position each tick. It only reads: it never changes your movement. Handy for tuning jumps and routes. Teleports are not counted as speed.");
        ctx.tooltip("show graph", "Draws the last three seconds of your speed as bars under the number.");
        ctx.tooltip("show airtime", "Shows how many ticks you have been off the ground.");
    }
}
