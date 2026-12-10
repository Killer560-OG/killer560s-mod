package com.killer560.hub.supporters;

import com.killer560.hub.cape.CapeConfig;
import com.killer560.hub.gui.tab.CosmeticsTab;
import com.killer560.hub.gui.tab.NickhiderTab;
import com.killer560.hub.gui.tab.TrailTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.namechanger.NameChangerConfig;
import com.killer560.hub.namechanger.NameChangerFeature;
import com.killer560.hub.trail.RibbonTrailConfig;
import com.killer560.hub.trail.TrailConfig;
import com.killer560.hub.trail.TrailFeature;

/** Player Cosmetics, Nickhider and Trail: supporters, namechanger, trail, mobskin and cape are one module (they call each other). */
public final class CosmeticsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("namechanger", "social/namechanger");
        ctx.path("supporters", "social/supporters");
        ctx.path("trail", "interface/trail");
        ctx.path("ribbontrail", "interface/ribbontrail");
        ctx.menuFile();
        ctx.card("Cosmetics", CosmeticsTab::new);
        ctx.card("Cosmetics", NickhiderTab::new);
        ctx.card("Cosmetics", TrailTab::new);
        ctx.config(TrailConfig::load);
        ctx.config(RibbonTrailConfig::load);
        ctx.config(SupportersConfig::load);
        ctx.config(NameChangerConfig::load);
        ctx.config(CapeConfig::load);
        NameChangerFeature.register();
        TrailFeature.register();
        SupportersFeature.register();
    }
}
