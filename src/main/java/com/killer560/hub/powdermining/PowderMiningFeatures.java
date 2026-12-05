package com.killer560.hub.powdermining;

import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.util.FeatureGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

/**
 * The Crystal Hollows powder features: one registration, one tick and one world-render pass, beside miningqol.MiningQolFeatures.
 */
public final class PowderMiningFeatures {

    private PowderMiningFeatures() {
    }

    public static void register() {
        PowderMiningConfig.getInstance();
        com.killer560.hub.util.PerTickServerClock.register();
        PowderChat.register();
        HudElementRegistry.register(new TreasureChests.Timer());
        HudElementRegistry.register(new PowderTracker.Hud());
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PowderMiningFeatures", client -> {
            PowderChat.tick(client);
            TreasureChests.tick(client);
            LockpickHelper.tick();
        }));
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("PowderChestTriggerbot", PowderChestTriggerbot::tick));
            net.fabricmc.fabric.api.event.player.AttackBlockCallback.EVENT.register((player, level, hand, pos, dir) -> {
                if (level.isClientSide()) PowderChestTriggerbot.onDigStart(pos);
                return net.minecraft.world.InteractionResult.PASS;
            });
        }
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            try {
                TreasureChests.render(context);
                LockpickHelper.render(context);
            } catch (RuntimeException e) {
                com.killer560.hub.util.ModLog.get("killer560smod-powdermining").error("[PowderMining] render failed", e);
            }
        });
    }
}
