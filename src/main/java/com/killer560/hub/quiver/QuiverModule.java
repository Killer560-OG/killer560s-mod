package com.killer560.hub.quiver;

import com.killer560.hub.gui.tab.QuiverDisplayTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Quiver Display's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class QuiverModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        QuiverDisplayFeature.register();
        HudElementRegistry.register(new QuiverDisplayFeature.QuiverHudElement());
        ctx.config(QuiverDisplayConfig::load);
        ctx.card("HUD", QuiverDisplayTab::new);
        ctx.blurb("QuiverDisplayTab", "Arrows left, as a HUD.");
        ctx.tooltip("low arrow alert", "Shows a title on screen once your arrows drop below the threshold.");
        ctx.tooltip("low arrow sound", "Plays a sound with the low arrow alert.");
        ctx.tooltip("quiver display", "Shows how many arrows you have left in a HUD line.");
        ctx.tooltip("low arrow text", "The low arrow title. & color codes work, and {count} is the arrows left.");
        ctx.tooltip("quiver text color", "Color of the Quiver Display's HUD line.");
        ctx.tooltip("show item name", "Shows the arrow's name in front of the count.");
        ctx.tooltip("low arrow threshold", "The alert fires when your arrows drop below this many (20 to 200).");
    }
}
