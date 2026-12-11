package com.killer560.hub.bloodrush;

import com.killer560.hub.gui.tab.BloodRushHelperTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Blood Rush Helper. */
public final class BloodRushModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", BloodRushHelperTab::new);
        ctx.config(BloodRushConfig::load);
        BloodRushHelperFeature.register();
    }
}
