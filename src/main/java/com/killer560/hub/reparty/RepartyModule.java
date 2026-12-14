package com.killer560.hub.reparty;

import com.killer560.hub.gui.ModuleKeybinds;
import com.killer560.hub.gui.tab.CustomCommandsTab;
import com.killer560.hub.gui.tab.RepartyTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Reparty, a section of the Custom Commands card. */
public final class RepartyModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        CustomCommandsTab.reparty = RepartyTab::new;
        ctx.keybindExtra(ModuleKeybinds.REPARTY_ID, "Reparty", ModuleKeybinds.REPARTY_LABEL,
                () -> RepartyConfig.getInstance().getEnabledRaw(), v -> RepartyConfig.getInstance().setEnabled(v),
                () -> RepartyConfig.getInstance().save());
        ctx.config(RepartyConfig::load);
        RepartyFeature.register();
    }
}
