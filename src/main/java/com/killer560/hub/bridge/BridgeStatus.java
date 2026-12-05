package com.killer560.hub.bridge;

import com.killer560.hub.util.ModChat;

/** What one adapter is doing right now - the per-mod status line on the settings tab. */
public enum BridgeStatus {

    OFF("off", ModChat.DIM),
    /** The real mod is installed and holds the connection; opening a second could kick it, so LocalModBridge reads its state instead. */
    SKIPPED_INSTALLED("skipped - installed here, it uses its own connection", ModChat.DIM),
    NOT_ON_HYPIXEL("idle - Hypixel only", ModChat.DIM),
    /** On and on Hypixel, but the grouping this socket needs does not apply yet; the detail says which. */
    WAITING("idle", ModChat.DIM),
    AUTHENTICATING("signing in", ModChat.LIGHT_ORANGE),
    CONNECTING("connecting", ModChat.LIGHT_ORANGE),
    CONNECTED("connected", ModChat.GOOD),
    RETRYING("reconnecting", ModChat.LIGHT_ORANGE),
    /** Stays down for the session; toggling the setting off and on retries. */
    AUTH_FAILED("sign-in failed - gave up for this session", ModChat.BAD);

    public final String label;
    public final int colour;

    BridgeStatus(String label, int colour) {
        this.label = label;
        this.colour = colour;
    }
}
