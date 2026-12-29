package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;

/** Persisted Blaze Solver settings, see {@link BlazeSolverFeature}. Ships disabled by default. */
public final class BlazeSolverConfig extends SolverConfigBase {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-blazesolver.json");

    private static BlazeSolverConfig instance;

    private boolean showLines = true;

    @Override String room() { return "Higher Blaze"; }

    private BlazeSolverConfig() {
    }

    public static BlazeSolverConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        BlazeSolverConfig cfg = new BlazeSolverConfig();
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.showLines = ConfigJson.getBool(obj, "showLines", true);
        }
        instance = cfg;
        if (obj != null && obj.has("fillBox")) {
            SolverEspConfig.getInstance().migrateFill(SolverEspConfig.Solver.BLAZE, ConfigJson.getBool(obj, "fillBox", false));
            cfg.save();
        }
        com.killer560.hub.util.FeatureBits.changed();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("showLines", showLines);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isShowLines() { return showLines; }

    public void setShowLines(boolean showLines) { this.showLines = showLines; }
}
