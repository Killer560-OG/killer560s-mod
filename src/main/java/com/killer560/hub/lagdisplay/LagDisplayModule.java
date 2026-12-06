package com.killer560.hub.lagdisplay;

import com.killer560.hub.gui.tab.LagDisplayTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Performance HUD's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class LagDisplayModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        LagDisplayFeature.register();
        HudElementRegistry.register(new LagDisplayFeature.LagHudElement());
        ctx.config(LagDisplayConfig::load);
        com.killer560.hub.bugreport.ReportSnapshot.line(30, "Server TPS estimate (-1 = unknown)", () -> String.format(java.util.Locale.US, "%.1f", LagDisplayFeature.tps()));
        ctx.card("HUD", LagDisplayTab::new);
        ctx.blurb("LagDisplayTab", "TPS, ping, FPS and stutter HUD.");
        ctx.tooltip("color by value", "Colors the TPS, ping and FPS numbers by how good they are.");
        ctx.tooltip("cps counter", "Shows your left and right clicks per second.");
        ctx.tooltip("performance hud", "Shows TPS, ping, FPS, frame times and a click counter in one movable HUD element.");
    }
}
