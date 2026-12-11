package com.killer560.hub.dungeonalerts;

import com.killer560.hub.gui.tab.BreakerChargesTab;
import com.killer560.hub.gui.tab.ClassColorsTab;
import com.killer560.hub.gui.tab.DungeonAlertsTab;
import com.killer560.hub.gui.tab.LowHealthAlertTab;
import com.killer560.hub.gui.tab.TerracottaTimerTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Dungeon Alerts, Low Health Alert, Class Colors, Breaker Charges, Terracotta Timer, Secret Sound and Secret Clicked. */
public final class DungeonAlertsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", ClassColorsTab::new);
        ctx.card("Dungeons", BreakerChargesTab::new);
        ctx.card("Dungeons", TerracottaTimerTab::new);
        ctx.card("Dungeons", DungeonAlertsTab::new);
        ctx.card("Dungeons", LowHealthAlertTab::new);
        ctx.config(DungeonAlertsConfig::load);
        com.killer560.hub.dungeonalerts.DungeonAlertsFeature.register();
        com.killer560.hub.dungeonalerts.DungeonAlertsFeature.hudElements().forEach(HudElementRegistry::register);
    }
}
