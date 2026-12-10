package com.killer560.hub.armorhud;

import com.killer560.hub.gui.tab.ArmorHudTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Armor HUD: worn armor and the cached Skyblock equipment. */
public final class ArmorHudModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", ArmorHudTab::new);
        ctx.config(ArmorHudConfig::load);
        ArmorHudFeature.register();
        HudElementRegistry.register(ArmorHudFeature.Element.INSTANCE);
    }
}
