package com.killer560.hub.witherdragons;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AutoDebuffTab;
import com.killer560.hub.gui.tab.RelicHelpersTab;
import com.killer560.hub.gui.tab.WitherDragonsTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Wither Dragons, King Relics and Relic Helpers. */
public final class WitherDragonsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", WitherDragonsTab::new);
        ctx.card("Dungeons", RelicHelpersTab::new);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoDebuffTab::new);
        }
        ctx.config(RelicHelpersConfig::load);
        ctx.config(WitherDragonsConfig::load);
        com.killer560.hub.witherdragons.WitherDragonsFeature.register();
        HudElementRegistry.register(new com.killer560.hub.witherdragons.WitherDragonsFeature.DragonTimersHudElement());
        HudElementRegistry.register(new com.killer560.hub.witherdragons.KingRelicsFeature.RelicTimerHudElement());
        com.killer560.hub.witherdragons.RelicHelpersFeature.register();
        com.killer560.hub.witherdragons.P5State.classOverride(() -> com.killer560.hub.witherdragons.WitherDragonsConfig.getInstance().getClassOverride().clazz);
        com.killer560.hub.witherdragons.WitherDragon.typeNames(() -> com.killer560.hub.witherdragons.WitherDragonsConfig.getInstance().getNameStyle()
                == com.killer560.hub.witherdragons.WitherDragonsConfig.NameStyle.TYPE);
    }
}
