package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;

/** Persisted Ice Fill Solver settings, see {@link IceFillSolverFeature}. Ships disabled by default. */
public final class IceFillSolverConfig extends SolverConfigBase {

    /** The old line color presets, kept only so an old file's "lineColor" loads as its color. */
    public enum LineColor {
        LIME(0.3f, 1.0f, 0.3f),
        MAGENTA(1.0f, 0.3f, 1.0f),
        ORANGE(1.0f, 0.6f, 0.1f),
        WHITE(1.0f, 1.0f, 1.0f),
        RED(1.0f, 0.3f, 0.3f);

        public final float r;
        public final float g;
        public final float b;

        LineColor(float r, float g, float b) {
            this.r = r;
            this.g = g;
            this.b = b;
        }
    }

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-icefillsolver.json");

    private static IceFillSolverConfig instance;

    private boolean optimizedPath = false;
    /** Default line color: the old LIME preset. */
    public static final int DEFAULT_LINE_COLOR = argbOf(LineColor.LIME);
    /** The line color, picked in a color box. An old file's preset name under "lineColor" loads as its color. */
    private int lineColorArgb = DEFAULT_LINE_COLOR;
    /** Etherwarp Protection: see {@link IceFillSolverFeature#etherwarpVerdict}. */
    private boolean etherwarpProtection = false;

    @Override String room() { return "Ice Fill"; }

    private IceFillSolverConfig() {
    }

    public static IceFillSolverConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        IceFillSolverConfig cfg = new IceFillSolverConfig();
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.optimizedPath = ConfigJson.getBool(obj, "optimizedPath", false);
            if (obj.has("lineColorArgb")) {
                cfg.lineColorArgb = (int) ConfigJson.getLong(obj, "lineColorArgb", DEFAULT_LINE_COLOR);
            } else {
                cfg.lineColorArgb = argbOf(ConfigJson.getEnum(obj, "lineColor", LineColor.class, LineColor.LIME));
            }
            cfg.etherwarpProtection = ConfigJson.getBool(obj, "etherwarpProtection", false);
        }
        instance = cfg;
        com.killer560.hub.util.FeatureBits.changed();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("optimizedPath", optimizedPath);
        obj.addProperty("lineColorArgb", lineColorArgb);
        obj.addProperty("etherwarpProtection", etherwarpProtection);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** The "hard" path set: a different, usually shorter or riskier valid route than the "easy" one. */
    public boolean isOptimizedPath() { return optimizedPath; }

    public void setOptimizedPath(boolean optimizedPath) { this.optimizedPath = optimizedPath; }

    public int getLineColorArgb() { return lineColorArgb; }

    public void setLineColorArgb(int argb) { this.lineColorArgb = argb; }

    public boolean isEtherwarpProtection() { return etherwarpProtection; }

    public void setEtherwarpProtection(boolean etherwarpProtection) { this.etherwarpProtection = etherwarpProtection; }

    /** A preset as an opaque ARGB color. */
    static int argbOf(LineColor c) {
        return 0xFF000000 | (Math.round(c.r * 255) << 16) | (Math.round(c.g * 255) << 8) | Math.round(c.b * 255);
    }
}
