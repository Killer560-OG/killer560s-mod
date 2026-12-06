package com.killer560.hub.position;

import com.killer560.hub.gui.tab.PositionTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Advanced Position's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class PositionModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        HudElementRegistry.register(PositionFeature.PositionHudElement.INSTANCE);
        ctx.config(PositionConfig::load);
        ctx.card("HUD", PositionTab::new);
        ctx.blurb("PositionTab", "Exact X, Y and Z HUD.");
    }
}
