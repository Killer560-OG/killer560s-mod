package com.killer560.hub.cheatutils;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.CheatSecretsTab;
import com.killer560.hub.leftclicksecrets.LeftClickSecretsConfig;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.secrettrigger.SecretTriggerbotConfig;

/** Secret Aura, Full Block, Secret Triggerbot and Left Click Secrets. */
public final class SecretAuraModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        com.killer560.hub.secrettrigger.SecretTriggerbotFeature.register();
        ctx.config(SecretTriggerbotConfig::load);
        ctx.config(LeftClickSecretsConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", CheatSecretsTab::new);
        }
    }
}
