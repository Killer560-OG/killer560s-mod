package com.killer560.hub.denicker;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Persisted Denicker settings - see {@link DenickerFeature}. Off by default. */
public final class DenickerConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-denicker.json");

    private static DenickerConfig instance;

    private boolean enabled = false;
    private boolean tagNames = false;

    private DenickerConfig() {
    }

    public static DenickerConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        DenickerConfig cfg = new DenickerConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", cfg.enabled);
            cfg.tagNames = ConfigJson.getBool(obj, "tagNames", cfg.tagNames);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("tagNames", tagNames);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** True: a nicked player's name tag carries a small "[Nicked]" tag, or the guessed real name. */
    public boolean isTagNames() {
        return tagNames;
    }

    public void setTagNames(boolean tagNames) {
        this.tagNames = tagNames;
    }
}
