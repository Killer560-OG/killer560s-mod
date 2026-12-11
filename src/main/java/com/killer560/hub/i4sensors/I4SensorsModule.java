package com.killer560.hub.i4sensors;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoI4Tab;
import com.killer560.hub.gui.tab.I4SensorsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** i4 Sensors and Auto i4. */
public final class I4SensorsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        I4SensorsFeature.register();
        AutoI4Feature.register();
        ctx.config(I4SensorsConfig::load);
        ctx.card("Dungeons", I4SensorsTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoI4Tab::new);
        }
    }
}
