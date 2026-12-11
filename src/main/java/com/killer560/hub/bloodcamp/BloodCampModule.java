package com.killer560.hub.bloodcamp;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoBloodCampTab;
import com.killer560.hub.gui.tab.BloodCampTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Blood Camp and Auto Blood Camp. */
public final class BloodCampModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        BloodCampFeature.register();
        BloodCampFeature.hudElements().forEach(HudElementRegistry::register);
        ctx.config(BloodCampConfig::load);
        ctx.card("Dungeons", BloodCampTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoBloodCampTab::new);
        }
    }
}
