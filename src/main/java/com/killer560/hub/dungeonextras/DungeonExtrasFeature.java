package com.killer560.hub.dungeonextras;

import com.killer560.hub.util.FeatureGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

/** Registers Custom Mage Beam, Auto Dialogue and Breaker Aura. */
public final class DungeonExtrasFeature {

    private static final com.killer560.hub.util.StreamSafeOverlay.Key BREAKER_SAFE =
            com.killer560.hub.util.StreamSafeOverlay.key("Breaker Aura", com.killer560.hub.util.StreamSafeOverlay.Category.BLOCKS);


    private DungeonExtrasFeature() {
    }

    public static void register() {
        AutoDialogueFeature.register();
        DungeonExtrasConfig.getInstance();
        // Migrates his old breakerAuraSelected picks into config/killer560/dungeons/breakeraura/killer560smod-breakeraura/default.json (if that
        // folder has no file yet) before anything ticks, and loads whichever config is active.
        BreakerAuraStore.getInstance();
        BreakerAuraCommands.register();
        // BREAKER AURA TICKS AT THE START OF THE TICK: a vanilla client sends its dig packet earlier in Minecraft#tick than the
        // movement packet, and END_CLIENT_TICK runs after it, so a break hung there goes out in an order no vanilla client
        // produces (GrimAC "Post - player digging" on every break). ActionGate resolves priority by the PREVIOUS tick, so
        // handler order does not matter.
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("BreakerAuraFeature.onClientTick", BreakerAuraFeature::onClientTick));
        // A Blink Charge shot's ticks mine what he runs into, as real ticks would.
        com.killer560.hub.blink.BlinkCharge.addShotTickHook(BreakerAuraFeature::onClientTick);
        // At the start of the tick: its packet then goes out ahead of the movement, like a chat click does.
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("AutoDialogue", AutoDialogueFeature::onClientTick));
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("DungeonExtrasFeature", client -> {
            MageBeamFeature.onClientTick(client);
            ManualBreakMonitor.onClientTick(client);
            ForeignBreakerProbe.onClientTick(client);
        }));
        LevelRenderEvents.COLLECT_SUBMITS.register(com.killer560.hub.util.FeatureGuard.collectFeatures(
                com.killer560.hub.util.FeatureBits.register("Mage Beam render", () -> DungeonExtrasConfig.getInstance().isMageBeamEnabledRaw()), MageBeamFeature::onWorldRender));
        // Breaker Aura's Waypoint display draws through walls; the pipelines must exist before the first frame.
        com.killer560.hub.util.WorldRenderUtils.initThroughWalls();
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register(context -> BREAKER_SAFE.draw(context, true, BreakerAuraFeature::onWorldRender));
    }
}
