package com.killer560.hub.accounts;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.accounts.core.HypixelBanStatus;
import com.killer560.hub.accounts.core.SharedBanStatusStore;
import com.killer560.hub.shared.SharedWriter;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.multiplayer.ServerData;

import java.util.Locale;

/**
 * Confirms "not banned" the other way around from DisconnectedScreenMixin: if a Hypixel connection
 * attempt actually succeeds (the client reaches Play state on that server) without ever hitting a
 * ban-looking disconnect, that's positive evidence the account isn't banned right now.
 */
public final class HypixelJoinWatcher {

    private HypixelJoinWatcher() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("HypixelJoinWatcher.onTick", HypixelJoinWatcher::onTick));
    }

    private static void onTick(Minecraft minecraft) {
        if (!PendingConnection.isPending()) {
            return;
        }
        ServerData server = minecraft.getCurrentServer();
        if (server == null || server.ip == null || !server.ip.toLowerCase(Locale.US).contains("hypixel.net")) {
            return;
        }
        PendingConnection.clear();
        User user = minecraft.getUser();
        if (user != null) {
            String id = user.getProfileId().toString();
            SharedWriter.submit(() -> SharedBanStatusStore.recordStatus(id, HypixelBanStatus.notBanned()));
        }
    }
}
