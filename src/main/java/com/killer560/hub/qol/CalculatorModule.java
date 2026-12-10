package com.killer560.hub.qol;

import com.killer560.hub.gui.tab.CalculatorTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Calculator: /calc and sums on signs. */
public final class CalculatorModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Misc", CalculatorTab::new);
        ctx.config(CalculatorConfig::load);
        CalculatorFeature.register();
    }
}
