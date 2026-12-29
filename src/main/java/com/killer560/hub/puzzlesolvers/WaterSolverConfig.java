package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;

/** Persisted Water Board Solver settings, see {@link WaterSolverFeature}. Ships disabled by default. */
public final class WaterSolverConfig extends SolverConfigBase {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-watersolver.json");

    private static WaterSolverConfig instance;

    private boolean optimizedPath = false;
    private boolean showTracer = true;
    private boolean crosshairTracer = false;
    /** The most {@link #getReplanReactionTicks} can be set to: 3 s. */
    public static final int MAX_REPLAN_REACTION = 60;
    static final int DEFAULT_REPLAN_REACTION = 15;
    private int replanReactionTicks = DEFAULT_REPLAN_REACTION;
    private int precisionTicks = WaterReplanner.WIDEST;

    @Override String room() { return "Water Board"; }

    private WaterSolverConfig() {
    }

    public static WaterSolverConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        WaterSolverConfig cfg = new WaterSolverConfig();
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.optimizedPath = ConfigJson.getBool(obj, "optimizedPath", false);
            cfg.showTracer = ConfigJson.getBool(obj, "showTracer", true);
            cfg.crosshairTracer = ConfigJson.getBool(obj, "crosshairTracer", false);
            cfg.setReplanReactionTicks(ConfigJson.getInt(obj, "replanReactionTicks", DEFAULT_REPLAN_REACTION));
            cfg.setPrecisionTicks(ConfigJson.getInt(obj, "precisionTicks", WaterReplanner.WIDEST));
        }
        instance = cfg;
        com.killer560.hub.util.FeatureBits.changed();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("optimizedPath", optimizedPath);
        obj.addProperty("showTracer", showTracer);
        obj.addProperty("crosshairTracer", crosshairTracer);
        obj.addProperty("replanReactionTicks", replanReactionTicks);
        obj.addProperty("precisionTicks", precisionTicks);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** The "optimized" lever-timing set: a different, equally valid solve than the default. */
    public boolean isOptimizedPath() { return optimizedPath; }

    public void setOptimizedPath(boolean optimizedPath) { this.optimizedPath = optimizedPath; }

    public boolean isShowTracer() { return showTracer; }

    public void setShowTracer(boolean showTracer) { this.showTracer = showTracer; }

    public boolean isCrosshairTracer() { return crosshairTracer; }

    public void setCrosshairTracer(boolean crosshairTracer) { this.crosshairTracer = crosshairTracer; }

    /** Least ticks from new clicks appearing after a mistake to the first of them. */
    public int getReplanReactionTicks() { return replanReactionTicks; }

    public void setReplanReactionTicks(int ticks) { this.replanReactionTicks = Math.clamp(ticks, 0, MAX_REPLAN_REACTION); }

    /** Ticks a timed click may be off in the optimized solutions, fewer for faster ones. The most is the solver's usual room. */
    public int getPrecisionTicks() { return precisionTicks; }

    public void setPrecisionTicks(int ticks) { this.precisionTicks = Math.clamp(ticks, 0, WaterReplanner.WIDEST); }
}
