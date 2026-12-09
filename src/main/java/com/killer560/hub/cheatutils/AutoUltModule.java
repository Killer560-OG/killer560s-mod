package com.killer560.hub.cheatutils;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoUltTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Auto Ult: its ticks (inside the Cheat Utils group's), menu card and texts. */
public final class AutoUltModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        CheatUtilsGroup.join(AutoUltFeature::tick, null, AutoUltFeature::onChat);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoUltTab::new);
        }
        ctx.blurb("AutoUltTab", "Uses your Ultimate on boss lines.");
        ctx.tooltip("auto ult", "Uses your class Ultimate on chosen F7/M7 boss lines (cheat build only).");
        ctx.tooltip("auto ult/mage", "Auto Ult fires while you are playing Mage.");
        ctx.tooltip("auto ult/tank", "Auto Ult fires while you are playing Tank (on by default).");
        ctx.tooltip("auto ult/healer", "Auto Ult fires while you are playing Healer (on by default). Wish On Clear needs it too.");
        ctx.tooltip("auto ult/archer", "Auto Ult fires while you are playing Archer.");
        ctx.tooltip("auto ult/berserker", "Auto Ult fires while you are playing Berserker.");
        ctx.tooltip("auto ult/wish on clear", "Healer only: during the clear, uses Wish when a teammate's health on the sidebar turns red, or your own falls under 30%. It tries once, then waits for Hypixel to say Wish is ready again (or for the cooldown Hypixel names), so it never keeps trying while Wish is on cooldown.");
    }
}
