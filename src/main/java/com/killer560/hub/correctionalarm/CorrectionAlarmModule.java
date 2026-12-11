package com.killer560.hub.correctionalarm;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.util.ModSounds;

/** Correction Alarm: the siren on a server position correction. Without the module nothing sounds; a correction still stops nothing. */
public final class CorrectionAlarmModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ModSounds.alarmVolume = () -> {
            CorrectionAlarmConfig cfg = CorrectionAlarmConfig.getInstance();
            return cfg.isEnabled() ? cfg.getVolume() : 0f;
        };
        ctx.config(CorrectionAlarmConfig::load);
        ctx.blurb("CorrectionAlarmTab", "Siren on a position fix.");
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.homeCard(100, com.killer560.hub.gui.tab.CorrectionAlarmTab::new);
        }
        ctx.tooltip("correction alarm", "Plays a siren when the server corrects your position during an automation. Nothing is stopped; the mod carries on from the corrected position.");
        ctx.tooltip("alarm volume", "How loud the Correction Alarm plays, 0-100%.");
    }
}
