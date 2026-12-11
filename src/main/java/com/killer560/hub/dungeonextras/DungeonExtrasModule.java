package com.killer560.hub.dungeonextras;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoDialogueTab;
import com.killer560.hub.gui.tab.BreakerAuraTab;
import com.killer560.hub.gui.tab.CustomMageBeamTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auto Dialogue, Breaker Aura and Custom Mage Beam. */
public final class DungeonExtrasModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        DungeonExtrasFeature.register();
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoDialogueTab::new);
            ctx.card("Dungeons", BreakerAuraTab::new);
        }
        ctx.card("Dungeons", CustomMageBeamTab::new);
    }
}
