package com.killer560.hub.secrets;

import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Secrets: hitboxes, Full Block and the Secrets cards, registered at its old place in the boot (ModBoot). */
public final class SecretsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.card("Dungeons", com.killer560.hub.gui.tab.SecretsTab::new);
        com.killer560.hub.secrets.FullBlockIgnore.register();
    }
}
