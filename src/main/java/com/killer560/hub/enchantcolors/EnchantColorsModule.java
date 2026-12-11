package com.killer560.hub.enchantcolors;

import com.killer560.hub.gui.tab.EnchantColorsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Enchants: enchant names colored by tier. */
public final class EnchantColorsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", EnchantColorsTab::new);
        ctx.config(EnchantColorsConfig::load);
        EnchantColorsFeature.register();
    }
}
