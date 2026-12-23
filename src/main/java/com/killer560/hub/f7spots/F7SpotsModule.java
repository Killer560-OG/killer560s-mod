package com.killer560.hub.f7spots;

import com.killer560.hub.gui.tab.LastBreathHelperTab;
import com.killer560.hub.gui.tab.StandingSpotsTab;
import com.killer560.hub.gui.tab.WitherAimSpotsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** The F7/M7 spot cards: Last Breath Helper, Wither Aim Spots (with Storm Bow) and Standing Spots. */
public final class F7SpotsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", LastBreathHelperTab::new);
        ctx.card("Dungeons", WitherAimSpotsTab::new);
        ctx.card("Dungeons", StandingSpotsTab::new);
        ctx.config(LastBreathHelperConfig::load);
        ctx.config(WitherAimSpotsConfig::load);
        ctx.config(StandingSpotsConfig::load);
        F7SpotsFeature.register();
    }
}
