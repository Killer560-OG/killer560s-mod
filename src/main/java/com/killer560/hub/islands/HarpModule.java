package com.killer560.hub.islands;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoHarpTab;
import com.killer560.hub.gui.tab.HarpHelperTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Melody's Harp Helper, and Auto Harp on the cheat build. */
public final class HarpModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Items", HarpHelperTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Items", AutoHarpTab::new);
        }
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            AutoHarpFeature.register();
            HarpRepeat.register();
        }
        HarpHelperFeature.register();
    }
}
