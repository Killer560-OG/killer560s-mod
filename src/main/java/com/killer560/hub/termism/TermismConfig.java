package com.killer560.hub.termism;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Termism's ON/OFF switch. OFF: no /termism command (hidden from auto-fill) and no practice screen. */
public final class TermismConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-termism.json");
    private static volatile boolean enabled = true;
    private static volatile boolean loaded;

    private TermismConfig() {
    }

    public static boolean isEnabled() {
        if (!loaded) {
            load();
        }
        return enabled;
    }

    public static void setEnabled(boolean v) {
        enabled = v;
        loaded = true;
    }

    public static void load() {
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        enabled = obj == null || ConfigJson.getBool(obj, "enabled", true);
        loaded = true;
    }

    public static void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        ConfigJson.write(CONFIG_PATH, obj);
    }
}
