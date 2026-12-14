package com.killer560.hub.modchat;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.relay.RelayEndpoint;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persisted Mod Chat settings ({@link ModChatFeature}). On by default (SharingDefaults v2); received messages print into
 * chat by default (see {@link #RECEIVE_DEFAULT_KEY}). The old Party/Lobby choice ({@code roomMode}, {@code partyRoom}) is
 * gone: lines reach the lobby, or the party while Hypixel's chat channel is party. An old file's key is dropped on save.
 */
public final class ModChatConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-modchat.json");

    /** Written by every save; its absence marks a file from before Log To Chat defaulted ON. */
    static final String RECEIVE_DEFAULT_KEY = "receiveDefaultV2";

    private static ModChatConfig instance;

    private boolean enabled = true;
    /** Legacy relay address: read so an old config parses, never written or used (the address is baked into RelayEndpoint). */
    private String legacyRelayUrlIgnored = "";
    /** While Hypixel has him muted, lines typed in all chat go to Mod Chat instead (default OFF). */
    private boolean mutedToModChat;
    /** Received messages printed into the chat window (else only a short overlay). */
    private boolean logToChat = true;

    private ModChatConfig() {
    }

    public static ModChatConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new ModChatConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            ModChatConfig cfg = new ModChatConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", true);
            cfg.legacyRelayUrlIgnored = ConfigJson.getString(obj, "relayUrl", "");
            cfg.mutedToModChat = ConfigJson.getBool(obj, "mutedToModChat", false);
            // A file written before RECEIVE_DEFAULT_KEY saved logToChat=false only because that was the default, so it
            // is switched ON once and the key written; after that the player's choice is kept (decided by the key's presence).
            boolean receiveDefaultApplied = obj.has(RECEIVE_DEFAULT_KEY);
            cfg.logToChat = receiveDefaultApplied ? ConfigJson.getBool(obj, "logToChat", true) : true;
            instance = cfg;
            if (!receiveDefaultApplied) {
                cfg.save();
            }
        } catch (Exception e) {
            instance = new ModChatConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("mutedToModChat", mutedToModChat);
        obj.addProperty("logToChat", logToChat);
        obj.addProperty(RECEIVE_DEFAULT_KEY, true);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    /** The address used to connect. There is deliberately no way to change it. */
    public String getRelayUrl() { return RelayEndpoint.DEFAULT_BASE_URL; }

    public boolean isMutedToModChat() { return mutedToModChat; }

    public void setMutedToModChat(boolean value) { this.mutedToModChat = value; }

    /** Print received messages into the real chat window (default ON), so they can be read and scrolled back to;
     *  OFF shows each one only as a short overlay. */
    public boolean isLogToChat() { return logToChat; }

    public void setLogToChat(boolean logToChat) { this.logToChat = logToChat; }

}
