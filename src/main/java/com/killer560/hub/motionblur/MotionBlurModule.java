package com.killer560.hub.motionblur;

import com.killer560.hub.gui.tab.MotionBlurTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Motion Blur's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class MotionBlurModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        MotionBlurFeature.register();
        ctx.config(MotionBlurConfig::load);
        ctx.card("Misc", MotionBlurTab::new);
        ctx.blurb("MotionBlurTab", "Blends frames for motion blur.");
        ctx.tooltip("blur gui", "Also blurs the HUD and open menus.");
        ctx.tooltip("motion blur", "Blends each frame with the previous ones for a motion blur effect.");
    }
}
