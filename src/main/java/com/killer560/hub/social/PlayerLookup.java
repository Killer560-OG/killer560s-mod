package com.killer560.hub.social;

import net.minecraft.client.Minecraft;

import java.util.UUID;

/**
 * Live-presence check for the {@code social} package: "is this UUID on my own tab list right now". UUID and name
 * resolution goes through {@code players.PlayerNames}. The mod has no access to Hypixel's presence API, so the tab list
 * (same server instance) is the only signal, which the screens label "Nearby now" rather than "Online".
 */
final class PlayerLookup {

    private PlayerLookup() {
    }

    static boolean isOnlineNow(UUID id) {
        if (id == null) return false;
        Minecraft client = Minecraft.getInstance();
        return client.getConnection() != null && client.getConnection().getPlayerInfo(id) != null;
    }
}
