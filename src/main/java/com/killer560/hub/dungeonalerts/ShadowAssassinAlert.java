package com.killer560.hub.dungeonalerts;

import com.killer560.hub.secrets.DungeonState;
import net.minecraft.sounds.SoundEvents;

/**
 * Shadow Assassin Alert: Hypixel sends a {@code ClientboundInitializeBorderPacket} (the red border flash) when a Shadow
 * Assassin teleports behind you. It fires on every such packet except in the F2/F3 boss fights: an empty title with a
 * "Shadow Assassin!" subtitle, 35 ticks, no fades, and {@code BLAZE_HURT} (vol 1, pitch 1).
 */
final class ShadowAssassinAlert {

    private ShadowAssassinAlert() {
    }

    static void register() {
        // Packet hook lives in DungeonAlertsPacketMixin (handleInitializeBorder).
    }

    /** The subtitle, in the color he chose (purple by default). */
    static net.minecraft.network.chat.Component subtitle(DungeonAlertsConfig cfg) {
        return net.minecraft.network.chat.Component.literal("Shadow Assassin!").withStyle(
                net.minecraft.network.chat.Style.EMPTY.withColor(
                        net.minecraft.network.chat.TextColor.fromRgb(cfg.shadowAssassinColor & 0xFFFFFF)));
    }

    /** Called on the main thread for every ClientboundInitializeBorderPacket. */
    static void onInitializeBorder() {
        DungeonAlertsConfig cfg = DungeonAlertsConfig.getInstance();
        if (!cfg.shadowAssassinOn() || !DungeonState.isInDungeon()) {
            return;
        }
        int floor = DungeonAlertsFeature.floorNumber();
        if ((floor == 2 || floor == 3) && DungeonAlertsFeature.inBoss()) {
            return;
        }
        DungeonAlertsFeature.showTitle(net.minecraft.network.chat.Component.empty(), subtitle(cfg), 0, 35, 0);
        DungeonAlertsFeature.playSound(SoundEvents.BLAZE_HURT, 1.0f, 1.0f);
    }
}
