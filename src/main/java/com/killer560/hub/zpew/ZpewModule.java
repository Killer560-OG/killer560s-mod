package com.killer560.hub.zpew;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.ZeroPingEtherwarpTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** The Etherwarp card (Zero Ping Etherwarp and Left Click Etherwarp settings) and Zero Ping Etherwarp's mixins. Cheat only; the engines are lib-movement's. */
public final class ZpewModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", ZeroPingEtherwarpTab::new);
        }
        ctx.searchAlias("zpew", "zero ping etherwarp");
    }
}
