package com.killer560.hub.p4platform;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.puzzlesolvers.SolverEspConfig;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted P4 Platform Highlight settings - see {@link P4PlatformHighlightFeature}'s class doc for the
 *  real "highlight the 3x3 you need to mine after Goldor dies" this is built on. Ships
 *  disabled by default, same as every other new feature in this mod. */
public final class P4PlatformHighlightConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-p4platformhighlight.json");

    private static P4PlatformHighlightConfig instance;

    private boolean enabled = false;

    private P4PlatformHighlightConfig() {
    }

    public static P4PlatformHighlightConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** Loads, then tells FeatureBits a gated setting may have changed (profile apply reloads every config). */
    public static void load() {
        load0();
        com.killer560.hub.util.FeatureBits.changed();
    }

    private static void load0() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new P4PlatformHighlightConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            P4PlatformHighlightConfig cfg = new P4PlatformHighlightConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            instance = cfg;
            // p4style-1129: Filled Box and Color moved into the shared solver highlight rows (SolverEspConfig); carry an old file's values over once.
            if (obj.has("filled") || obj.has("color")) {
                SolverEspConfig se = SolverEspConfig.getInstance();
                se.setWaypointStyle(SolverEspConfig.Solver.P4_PLATFORM, ConfigJson.getBool(obj, "filled", true)
                        ? SolverEspConfig.WaypointStyle.FULL : SolverEspConfig.WaypointStyle.OUTLINE);
                if (obj.has("color")) {
                    se.setColor(SolverEspConfig.Solver.P4_PLATFORM, 0, ConfigJson.getInt(obj, "color", 0x33FFFF) & 0xFFFFFF);
                }
                se.save();
                cfg.save();
            }
        } catch (Exception e) {
            instance = new P4PlatformHighlightConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    /** The stored switch alone (no Skyblock Only gate): FeatureBits' gate. */
    public boolean isEnabledRaw() { return enabled; }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }
}
