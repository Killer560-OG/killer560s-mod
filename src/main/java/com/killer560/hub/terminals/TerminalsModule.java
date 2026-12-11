package com.killer560.hub.terminals;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoTerminalTab;
import com.killer560.hub.gui.tab.TerminalSolverTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Terminal Solver and Auto Terminal. */
public final class TerminalsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        TerminalQolFeature.register();
        ctx.config(TerminalQolConfig::load);
        ctx.config(TerminalSolverConfig::load);
        ctx.card("Dungeons", TerminalSolverTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoTerminalTab::new);
        }
    }

    @Override
    public void at(String point) {
        if ("extras".equals(point)) {
            FakeCursor.register();
            HoldToClickFeature.register();
            TerminalExtras.register();
        }
    }
}
