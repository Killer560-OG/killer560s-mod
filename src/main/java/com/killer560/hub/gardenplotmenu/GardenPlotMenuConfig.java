package com.killer560.hub.gardenplotmenu;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Persisted "Garden Plot Menu" settings - see {@link GardenPlotMenu}. Ships disabled. */
public final class GardenPlotMenuConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-gardenplot.json");

    private static GardenPlotMenuConfig instance;

    private boolean enabled = false;

    private GardenPlotMenuConfig() {
    }

    public static GardenPlotMenuConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        GardenPlotMenuConfig cfg = new GardenPlotMenuConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
