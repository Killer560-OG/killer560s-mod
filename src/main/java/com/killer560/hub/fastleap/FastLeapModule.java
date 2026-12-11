package com.killer560.hub.fastleap;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.FastLeapTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.util.FeatureGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/** Fast Leap. */
public final class FastLeapModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        FastLeapFeature.register();
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("QueueLeap.onEndTick", QueueLeap::onEndTick));
        }
        ctx.config(I4LeapConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", FastLeapTab::new);
        }
    }
}
