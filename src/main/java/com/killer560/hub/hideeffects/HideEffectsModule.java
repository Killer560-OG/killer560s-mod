package com.killer560.hub.hideeffects;

import com.killer560.hub.gui.tab.HidePotionEffectsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Hide Potion Effects. */
public final class HideEffectsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", HidePotionEffectsTab::new);
        ctx.config(HideEffectsConfig::load);
        HideEffectsFeature.register();
    }
}
