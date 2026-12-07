package com.killer560.hub.cheatutils;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoChocolateFactoryTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auto Chocolate Factory: its ticks (inside the Cheat Utils group's), menu card and texts. */
public final class AutoChocolateModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        CheatUtilsGroup.join(ChocolateFactoryFeature::tick, null, null);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Misc", AutoChocolateFactoryTab::new);
        }
        ctx.blurb("AutoChocolateFactoryTab", "Clicks the factory.");
        ctx.tooltip("auto chocolate factory", "Clicks for you while the Chocolate Factory menu is open (cheat build only).");
        ctx.tooltip("auto chocolate factory/min delay", "Shortest random wait between Auto Chocolate Factory clicks, 50-1500 ms (cheat build only).");
        ctx.tooltip("auto chocolate factory/max delay", "Longest random wait between Auto Chocolate Factory clicks, 50-1500 ms (cheat build only).");
    }
}
