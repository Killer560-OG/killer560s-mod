package com.killer560.hub.boss;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoLividTab;
import com.killer560.hub.gui.tab.LividSolverTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Livid Solver, and Auto Livid on the cheat build. */
public final class BossModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", LividSolverTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoLividTab::new);
        }
        ctx.config(LividSolverConfig::load);
        com.killer560.hub.boss.LividSolverFeature.register();
        com.killer560.hub.boss.AutoM5Feature.register();
        HudElementRegistry.register(new com.killer560.hub.boss.LividSolverFeature.InvulnTimerHudElement());
    }
}
