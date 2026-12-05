package com.killer560.hub.updatecheck;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Whether to say, once per launch, that a newer release exists - see {@link UpdateCheckFeature}.
 *
 * <p>On by default, so a stranger on a months-old jar is told. It is still ONE check per session, never polling;
 * the toggle turns it off.
 */
public final class UpdateCheckConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-updatecheck.json");

    private static UpdateCheckConfig instance;

    private boolean notifyOnStart = true;

    private UpdateCheckConfig() {
    }

    public static UpdateCheckConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new UpdateCheckConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            UpdateCheckConfig cfg = new UpdateCheckConfig();
            cfg.notifyOnStart = ConfigJson.getBool(obj, "notifyOnStart", true);
            instance = cfg;
        } catch (Exception e) {
            instance = new UpdateCheckConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("notifyOnStart", notifyOnStart);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isNotifyOnStart() { return notifyOnStart; }

    public void setNotifyOnStart(boolean v) { this.notifyOnStart = v; }
}
