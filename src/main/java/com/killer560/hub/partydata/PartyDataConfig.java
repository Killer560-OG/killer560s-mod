package com.killer560.hub.partydata;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.interop.InteropConfig;
import com.killer560.hub.modchat.ModChatConfig;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persisted "Share Dungeon Data With Party" setting ({@link PartyDataFeature}). Defaults ON only if Party Interop's
 * "Use Mod Relay" feed and Mod Chat are already on (otherwise sharing would do nothing); computed once, when the file
 * is first created.
 */
public final class PartyDataConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-partydata.json");

    private static PartyDataConfig instance;

    private boolean shareEnabled;

    private PartyDataConfig() {
    }

    public static PartyDataConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        // Information-sharing/receiving settings are ON by default; the relay connects for data even with Mod Chat off.
        boolean dependenciesOn = true;
        if (!Files.exists(CONFIG_PATH)) {
            PartyDataConfig cfg = new PartyDataConfig();
            cfg.shareEnabled = dependenciesOn;
            instance = cfg;
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            PartyDataConfig cfg = new PartyDataConfig();
            // A config that predates this key gets the same computed default as a new file.
            cfg.shareEnabled = ConfigJson.getBool(obj, "shareEnabled", dependenciesOn);
            instance = cfg;
        } catch (Exception e) {
            PartyDataConfig cfg = new PartyDataConfig();
            cfg.shareEnabled = dependenciesOn;
            instance = cfg;
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("shareEnabled", shareEnabled);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Publish OUR observed dungeon facts to the party over the relay; consuming is {@link InteropConfig#isRelayData()}. */
    public boolean isShareEnabled() { return shareEnabled; }

    public void setShareEnabled(boolean shareEnabled) { this.shareEnabled = shareEnabled; }
}
