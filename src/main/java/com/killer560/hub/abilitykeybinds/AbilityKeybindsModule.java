package com.killer560.hub.abilitykeybinds;

import com.killer560.hub.gui.tab.AbilityKeybindsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Ability Keybinds. */
public final class AbilityKeybindsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", AbilityKeybindsTab::new);
        ctx.config(AbilityKeybindsConfig::load);
        AbilityKeybindsFeature.register();
    }
}
