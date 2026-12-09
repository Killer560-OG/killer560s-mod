package com.killer560.hub.autojoinskyblock;

import com.killer560.hub.util.FeatureGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

import java.util.Locale;

/** Sends {@code /skyblock} shortly after the client first connects to Hypixel; any command the player sends within
 *  {@link #DELAY_MS} cancels it, see {@link ClientSendMessageEvents#COMMAND}. */
public final class AutoJoinSkyblockFeature {

    // Fire almost immediately after loading in rather than waiting several seconds.
    private static final long DELAY_MS = 500;

    // volatile: DISCONNECT (cancelPending) runs on the Netty thread, the tick on the render thread
    private static volatile boolean pending = false;
    private static volatile long fireAtMs = -1;
    // Hypixel switches servers (lobby, limbo, SkyBlock) over one connection and sends a fresh join each time;
    // only the first join of a connection arms, so leaving SkyBlock never joins it again.
    private static volatile Object armedConnection;

    private AutoJoinSkyblockFeature() {
    }

    public static void register() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> onJoin(handler.getConnection(), client));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            armedConnection = null;
            cancelPending();
        });
        // Fires for ANY outgoing command regardless of source, including our own sendCommand() call
        // below - cancelPending() is called there FIRST, before sendCommand(), so by the time this
        // listener runs for our own command, pending is already false and this is a no-op for it.
        ClientSendMessageEvents.COMMAND.register(command -> cancelPending());
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("AutoJoinSkyblockFeature.tick", AutoJoinSkyblockFeature::tick));
    }

    private static void onJoin(Object connection, Minecraft client) {
        if (!AutoJoinSkyblockConfig.getInstance().isEnabled() || connection == armedConnection) {
            return;
        }
        ServerData server = client.getCurrentServer();
        if (server == null || server.ip == null || !server.ip.toLowerCase(Locale.US).contains("hypixel.net")) {
            return;
        }
        armedConnection = connection;
        pending = true;
        fireAtMs = System.currentTimeMillis() + DELAY_MS;
    }

    private static void cancelPending() {
        pending = false;
    }

    private static void tick(Minecraft client) {
        if (!pending || System.currentTimeMillis() < fireAtMs) {
            return;
        }
        pending = false;
        if (client.player != null) {
            client.player.connection.sendCommand("skyblock");
        }
    }
}
