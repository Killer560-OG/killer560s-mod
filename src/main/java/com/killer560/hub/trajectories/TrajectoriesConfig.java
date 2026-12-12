package com.killer560.hub.trajectories;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Trajectories settings, see {@link TrajectoriesFeature}. */
public final class TrajectoriesConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-trajectories.json");

    private static TrajectoriesConfig instance;

    private boolean enabled = false;
    private boolean showBows = false;
    private boolean showPearls = true;
    private boolean showShortbows = true;
    private boolean showThrown = false;
    private int range = 30;
    /** Arc and landing box color as ARGB; 0 = the menu theme's accent. */
    private int color;

    private TrajectoriesConfig() {
    }

    public static TrajectoriesConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new TrajectoriesConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            TrajectoriesConfig cfg = new TrajectoriesConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.showBows = ConfigJson.getBool(obj, "showBows", false);
            cfg.showPearls = ConfigJson.getBool(obj, "showPearls", true);
            cfg.showShortbows = ConfigJson.getBool(obj, "showShortbows", true);
            cfg.showThrown = ConfigJson.getBool(obj, "showThrown", false);
            cfg.setRange(ConfigJson.getInt(obj, "range", 30));
            cfg.color = ConfigJson.getInt(obj, "color", 0);
            instance = cfg;
        } catch (Exception e) {
            instance = new TrajectoriesConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("showBows", showBows);
        obj.addProperty("showPearls", showPearls);
        obj.addProperty("showShortbows", showShortbows);
        obj.addProperty("showThrown", showThrown);
        obj.addProperty("color", color);
        obj.addProperty("range", range);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isShowBows() { return showBows; }

    public void setShowBows(boolean showBows) { this.showBows = showBows; }

    public boolean isShowPearls() { return showPearls; }

    public void setShowPearls(boolean showPearls) { this.showPearls = showPearls; }

    /** Skyblock shortbows: their full-power path while held, one arc per arrow. */
    public boolean isShowShortbows() { return showShortbows; }

    public void setShowShortbows(boolean showShortbows) { this.showShortbows = showShortbows; }

    public int getColor() { return color; }

    /** The set color, or the menu theme's accent (lifted on a light theme) while none is set. */
    public int effectiveColor() { return color != 0 ? color : themeColor(); }

    public static int themeColor() { return com.killer560.hub.gui.ThemeAccent.onDark(com.killer560.hub.gui.ThemeAccent.accent(0xFFFF8A1F)); }

    public void setColor(int argb) { this.color = argb == 0 ? 0 : argb | 0xFF000000; }

    /** Thrown snowballs and eggs fly like a pearl. */
    public boolean isShowThrown() { return showThrown; }

    public void setShowThrown(boolean showThrown) { this.showThrown = showThrown; }

    public int getRange() { return range; }

    public void setRange(int range) { this.range = Math.max(5, Math.min(120, range)); }
}
