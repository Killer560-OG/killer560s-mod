package com.killer560.hub.teammates;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Teammate Highlight settings, see {@link TeammatesFeature}; same layout as {@code mobesp.MobEspConfig}. */
public final class TeammatesConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-teammates.json");

    /** No Glow: the entity outline comes from the {@code cheatutils} WitherGlow mixins, which only ask {@code MobEspFeature}. */
    public enum Style {
        OUTLINE("Outline"), FILL("Fill"), FILLED("Fill + Outline");

        public final String label;

        Style(String label) {
            this.label = label;
        }
    }

    public static final int DEFAULT_UNKNOWN_COLOR = 0xFFFFFFFF;
    public static final float MIN_LINE_WIDTH = 1.0f;
    public static final float MAX_LINE_WIDTH = 10.0f;
    public static final double MIN_RANGE = 5.0;
    public static final double MAX_RANGE = 128.0;

    private static TeammatesConfig instance;

    private boolean enabled = false;
    private Style style = Style.OUTLINE;
    private float lineWidth = 2.0f;
    private double range = 64.0;
    private boolean highlightSelf = false;
    private boolean showName = false;
    private boolean showDistance = false;
    /** For a teammate whose class is not known yet. */
    private int unknownColor = DEFAULT_UNKNOWN_COLOR;
    /** Skip teammates the tab list shows as "(DEAD)" ({@code PartyTracker.isDead}). */
    private boolean skipDead = true;
    /** Cheat build only, see {@link #isThroughWalls()}. */
    private boolean throughWalls = false;

    private TeammatesConfig() {
    }

    public static TeammatesConfig getInstance() {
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

    /** The stored switch alone (no Skyblock Only gate): a FeatureBits gate. */
    public boolean isEnabledRaw() { return enabled; }

    private static void load0() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new TeammatesConfig();
            return;
        }
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            TeammatesConfig cfg = new TeammatesConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.style = ConfigJson.getEnum(obj, "style", Style.class, Style.OUTLINE);
            cfg.lineWidth = ConfigJson.getFloat(obj, "lineWidth", 2.0f);
            cfg.range = ConfigJson.getDouble(obj, "range", 64.0);
            cfg.highlightSelf = ConfigJson.getBool(obj, "highlightSelf", false);
            cfg.showName = ConfigJson.getBool(obj, "showName", false);
            cfg.showDistance = ConfigJson.getBool(obj, "showDistance", false);
            cfg.unknownColor = ConfigJson.getInt(obj, "unknownColor", DEFAULT_UNKNOWN_COLOR);
            cfg.skipDead = ConfigJson.getBool(obj, "skipDead", true);
            cfg.throughWalls = ConfigJson.getBool(obj, "throughWalls", false);
            instance = cfg;
        } catch (Exception e) {
            instance = new TeammatesConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("style", style.name());
        obj.addProperty("lineWidth", lineWidth);
        obj.addProperty("range", range);
        obj.addProperty("highlightSelf", highlightSelf);
        obj.addProperty("showName", showName);
        obj.addProperty("showDistance", showDistance);
        obj.addProperty("unknownColor", unknownColor);
        obj.addProperty("skipDead", skipDead);
        obj.addProperty("throughWalls", throughWalls);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Gated on Skyblock ({@code SkyblockGate.allows()}). */
    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    /** The stored value, ungated - for the settings tab label. */
    public boolean getEnabledRaw() { return enabled; }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled; com.killer560.hub.util.FeatureBits.changed();
    }

    public Style getStyle() { return style; }

    public void cycleStyle() { cycleStyle(1); }

    public void cycleStyle(int dir) {
        Style[] all = Style.values();
        style = all[Math.floorMod(style.ordinal() + dir, all.length)];
    }

    public float getLineWidth() { return lineWidth; }

    public void setLineWidth(float lineWidth) { this.lineWidth = Math.max(MIN_LINE_WIDTH, Math.min(MAX_LINE_WIDTH, lineWidth)); }

    public double getRange() { return range; }

    public void setRange(double range) { this.range = Math.max(MIN_RANGE, Math.min(MAX_RANGE, range)); }

    public boolean isHighlightSelf() { return highlightSelf; }

    public void setHighlightSelf(boolean highlightSelf) { this.highlightSelf = highlightSelf; }

    public boolean isShowName() { return showName; }

    public void setShowName(boolean showName) { this.showName = showName; }

    public boolean isShowDistance() { return showDistance; }

    public void setShowDistance(boolean showDistance) { this.showDistance = showDistance; }

    public int getUnknownColor() { return unknownColor; }

    public void setUnknownColor(int unknownColor) { this.unknownColor = unknownColor; }

    public boolean isSkipDead() { return skipDead; }

    public void setSkipDead(boolean skipDead) { this.skipDead = skipDead; }

    /** False (and always on the legit jar): line of sight required, depth-tested boxes. True: neither. */
    public boolean isThroughWalls() { return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && throughWalls; }

    public boolean getThroughWallsRaw() { return throughWalls; }

    public void setThroughWalls(boolean throughWalls) { this.throughWalls = throughWalls; }
}
