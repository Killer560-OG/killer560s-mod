package com.killer560.hub.mobesp;

import com.killer560.hub.gui.tab.MobEspTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Dungeon ESP: starred mob, blood mob and miniboss highlights, and ghost mobs. */
public final class MobEspModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", MobEspTab::new);
        ctx.config(MobEspConfig::load);
        MobEspFeature.register();
        com.killer560.hub.util.GlowHooks.mobGlow = e -> MobEspFeature.shouldGlow(e);
        com.killer560.hub.util.GlowHooks.mobColor = e -> MobEspFeature.glowColor(e);
        com.killer560.hub.util.StreamSafeOverlay.feature("Mob ESP",
                com.killer560.hub.util.StreamSafeOverlay.Category.MOBS, () -> MobEspConfig.getInstance().isStreamSafeRaw(),
                v -> { MobEspConfig.getInstance().setStreamSafe(v); MobEspConfig.getInstance().save(); });
    }
}
