package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;

/** Persisted Creeper Beams Solver settings, see {@link BeamsSolverFeature}. Ships disabled by default. */
public final class BeamsSolverConfig extends SolverConfigBase {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-beamssolver.json");

    private static BeamsSolverConfig instance;

    private boolean showTracer = true;
    private boolean hideOtherHighlights;
    private boolean hideCompletedBeams;

    /** Which lit pairs are drawn: every one, one at a time, or the current one and the next. */
    public enum ShowMode {
        ALL("All"), ONE("One At A Time"), NEXT("Next");

        public final String label;

        ShowMode(String label) {
            this.label = label;
        }
    }

    private ShowMode showMode = ShowMode.ALL;

    @Override String room() { return "Creeper Beams"; }

    private BeamsSolverConfig() {
    }

    public static BeamsSolverConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        BeamsSolverConfig cfg = new BeamsSolverConfig();
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.showTracer = ConfigJson.getBool(obj, "showTracer", true);
            cfg.hideOtherHighlights = ConfigJson.getBool(obj, "hideOtherHighlights", false);
            cfg.hideCompletedBeams = ConfigJson.getBool(obj, "hideCompletedBeams", false);
            cfg.showMode = ConfigJson.getEnum(obj, "showMode", ShowMode.class, ShowMode.ALL);
        }
        instance = cfg;
        com.killer560.hub.util.FeatureBits.changed();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("showTracer", showTracer);
        obj.addProperty("hideOtherHighlights", hideOtherHighlights);
        obj.addProperty("hideCompletedBeams", hideCompletedBeams);
        obj.addProperty("showMode", showMode.name());
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public ShowMode getShowMode() { return showMode; }

    public void setShowMode(ShowMode showMode) { this.showMode = showMode == null ? ShowMode.ALL : showMode; }

    public boolean isShowTracer() { return showTracer; }

    public void setShowTracer(boolean showTracer) { this.showTracer = showTracer; }

    public boolean isHideOtherHighlights() { return hideOtherHighlights; }

    public void setHideOtherHighlights(boolean on) { this.hideOtherHighlights = on; }

    public boolean isHideCompletedBeams() { return hideCompletedBeams; }

    public void setHideCompletedBeams(boolean on) { this.hideCompletedBeams = on; }
}
