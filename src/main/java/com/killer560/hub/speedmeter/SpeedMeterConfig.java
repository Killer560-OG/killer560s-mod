package com.killer560.hub.speedmeter;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.SkyblockGate;

import java.nio.file.Path;

/** Persisted Speed Meter settings - see {@link SpeedMeterFeature}. Off by default. */
public final class SpeedMeterConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-speedmeter.json");

    private static SpeedMeterConfig instance;

    private boolean enabled = false;
    private boolean showGraph = false;
    private boolean showAirtime = false;

    private SpeedMeterConfig() {
    }

    public static SpeedMeterConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        SpeedMeterConfig cfg = new SpeedMeterConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            cfg.enabled = ConfigJson.getBool(o, "enabled", cfg.enabled);
            cfg.showGraph = ConfigJson.getBool(o, "showGraph", cfg.showGraph);
            cfg.showAirtime = ConfigJson.getBool(o, "showAirtime", cfg.showAirtime);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.addProperty("showGraph", showGraph);
        o.addProperty("showAirtime", showAirtime);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** The switch with the Skyblock Only gate applied. */
    public boolean isEnabled() {
        return enabled && SkyblockGate.allows();
    }

    public boolean isEnabledRaw() {
        return enabled;
    }

    public void setEnabled(boolean v) {
        enabled = v;
    }

    public boolean isShowGraph() {
        return showGraph;
    }

    public void setShowGraph(boolean v) {
        showGraph = v;
    }

    public boolean isShowAirtime() {
        return showAirtime;
    }

    public void setShowAirtime(boolean v) {
        showAirtime = v;
    }
}
