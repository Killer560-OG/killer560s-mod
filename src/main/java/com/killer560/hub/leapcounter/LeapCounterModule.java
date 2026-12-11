package com.killer560.hub.leapcounter;

import com.killer560.hub.gui.tab.LeapCounterTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Leap Counter. */
public final class LeapCounterModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", LeapCounterTab::new);
        ctx.config(LeapCounterConfig::load);
        LeapCounterFeature.register();
    }
}
