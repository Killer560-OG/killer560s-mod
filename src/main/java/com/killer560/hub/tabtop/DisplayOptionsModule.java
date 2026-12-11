package com.killer560.hub.tabtop;

import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Display Options: Fullbright, No Fire, Tab On Top, registered at its old place in the boot (ModBoot). */
public final class DisplayOptionsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.card("Misc", com.killer560.hub.gui.tab.DisplayOptionsTab::new);
        com.killer560.hub.tabtop.TabOnTop.register();
    }
}
