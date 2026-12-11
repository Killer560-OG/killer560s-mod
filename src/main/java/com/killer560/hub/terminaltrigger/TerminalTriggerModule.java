package com.killer560.hub.terminaltrigger;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.TerminalTriggerbotTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Terminal Triggerbot. */
public final class TerminalTriggerModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        TerminalTriggerbotFeature.register();
        ctx.config(TerminalTriggerbotConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", TerminalTriggerbotTab::new);
        }
    }
}
