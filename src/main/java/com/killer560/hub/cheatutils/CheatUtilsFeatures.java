package com.killer560.hub.cheatutils;

import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.FeatureGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.network.chat.Component;

/**
 * Registers the Cheat Utils group: {@link SecretAuraFeature}, {@link AutoGfsFeature}, {@link AutoUltFeature},
 * {@link ChocolateFactoryFeature}, and {@link WitherEspFeature} (the F7/M7 boss-Wither detection Dungeon Mob Highlight
 * uses). Harmless on the legit build: every feature checks its {@link CheatUtilsConfig} master getter.
 */
public final class CheatUtilsFeatures {

    private CheatUtilsFeatures() {
    }

    public static void register() {
        // The three that send interactions go at the START of the tick (ActionGate's class doc): after the tick's
        // own movement packet it is an order no vanilla client produces. A Blink Charge shot's ticks click too.
        com.killer560.hub.blink.BlinkCharge.addShotTickHook(SecretAuraFeature::tick);
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("CheatUtils", client -> {
            SecretAuraFeature.tick(client);
            CheatUtilsGroup.start(client);
        }));
        // These two send no interactions: an ESP that only draws, and a GFS that sends a chat command.
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("CheatUtils", client -> {
            WitherEspFeature.tick(client);
            CheatUtilsGroup.end(client);
        }));
        // ChatObserver, not Fabric CHAT/GAME: other mods can cancel a server line via ALLOW_GAME and re-add their own
        // copy to ChatComponent, which Fabric listeners never see. Triggers are anchored server-format lines.
        ChatObserver.subscribe(CheatUtilsFeatures::onChat);
        CheatUtils.LOGGER.debug("[CheatUtils] Registered (cheatBuild={})", com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED);
    }

    private static void onChat(Component message) {
        String plain = ChatObserver.strip(message);
        if (plain == null) {
            return;
        }
        WitherEspFeature.onChat(plain);
        CheatUtilsGroup.chat(plain);
    }
}
