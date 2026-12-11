package com.killer560.hub.maskinvincibility;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoMaskTab;
import com.killer560.hub.gui.tab.MaskInvincibilityTab;
import com.killer560.hub.gui.tab.MaskKeybindsTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Mask Invincibility, Mask Keybinds and Auto Mask. */
public final class MaskInvincibilityModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        MaskInvincibilityFeature.register();
        HudElementRegistry.register(new MaskInvincibilityFeature.MaskInvincibilityHudElement());
        ctx.config(MaskInvincibilityConfig::load);
        ctx.card("Dungeons", MaskInvincibilityTab::new);
        ctx.card("Dungeons", MaskKeybindsTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoMaskTab::new);
        }
    }
}
