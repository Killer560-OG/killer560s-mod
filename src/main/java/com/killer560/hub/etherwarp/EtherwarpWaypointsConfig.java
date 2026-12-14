package com.killer560.hub.etherwarp;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Etherwarp Waypoints settings ({@code killer560smod-etherwarp.json}). The waypoints live in
 *  {@link EtherwarpWaypointsStore}'s own file. */
public final class EtherwarpWaypointsConfig {

    /** Filled, outline, or fill and outline: the same three choices as Secret Waypoints / the Etherwarp Overlay, each with its own enum. */
    public enum Style {
        FILLED("Filled"), OUTLINE("Outline"), FILL_AND_OUTLINE("Filled+Outline");

        public final String label;

        Style(String label) {
            this.label = label;
        }

        public Style next() {
            Style[] v = values();
            return v[(ordinal() + 1) % v.length];
        }

        public Style previous() {
            Style[] v = values();
            return v[(v.length + ordinal() - 1) % v.length];
        }
    }

    /** Which waypoints are drawn: the built-in read-only set, or the player's own. */
    public enum WaypointSet {
        DEFAULT("Default"), CUSTOM("Custom");

        public final String label;

        WaypointSet(String label) {
            this.label = label;
        }
    }

    /** Default highlight color: purple. */
    public static final int DEFAULT_COLOR = 0xFFAA00FF;

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-etherwarp.json");

    private static EtherwarpWaypointsConfig instance;

    private boolean enabled = false;
    // The box is the point of the feature, so it ships ON while the HUD list stays opt-in.
    private boolean highlightBlocks = false;
    private Style style = Style.FILL_AND_OUTLINE;
    private int color = DEFAULT_COLOR;
    /** Draw through walls. Off by default: these boxes mark a spot you are already standing next to, so the depth-tested look is kept. */
    private boolean throughWalls = false;
    private boolean preciseOutline = false;
    /** Numbers on the Default set; your own waypoints are always numbered. */
    private boolean numbered = false;
    private double highlightDistance = 64.0;
    private float lineWidth = 2f;
    /** Null until first asked, when the file has none: see {@link #getSet}. */
    private WaypointSet set;

    private EtherwarpWaypointsConfig() {
    }

    public static EtherwarpWaypointsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** A player with waypoints of their own starts on Custom, anyone else on Default. */
    public WaypointSet getSet() {
        if (set == null) {
            set = EtherwarpWaypointsStore.all().isEmpty() ? WaypointSet.DEFAULT : WaypointSet.CUSTOM;
        }
        return set;
    }

    public void setSet(WaypointSet set) {
        this.set = set;
    }

    public boolean isHighlightBlocks() {
        return highlightBlocks;
    }

    public void setHighlightBlocks(boolean v) {
        highlightBlocks = v; com.killer560.hub.util.FeatureBits.changed();
    }

    public Style getStyle() {
        return style;
    }

    public void setStyle(Style style) {
        this.style = style == null ? Style.FILL_AND_OUTLINE : style;
    }

    public int getColor() {
        return color;
    }

    public void setColor(int argb) {
        color = argb;
    }

    public boolean isPreciseOutline() {
        return preciseOutline;
    }

    public void setPreciseOutline(boolean preciseOutline) {
        this.preciseOutline = preciseOutline;
    }

    public boolean isNumbered() {
        return numbered;
    }

    public void setNumbered(boolean numbered) {
        this.numbered = numbered;
    }

    public boolean isThroughWalls() {
        return throughWalls;
    }

    public void setThroughWalls(boolean throughWalls) {
        this.throughWalls = throughWalls;
    }

    public float getLineWidth() { return lineWidth; }

    public void setLineWidth(float w) { this.lineWidth = Math.max(1f, Math.min(6f, w)); }

    public double getHighlightDistance() {
        return highlightDistance;
    }

    public void setHighlightDistance(double v) {
        highlightDistance = Math.max(8.0, Math.min(128.0, v));
    }

    /** The highlight color as r/g/b floats for the world renderer (alpha is handled per style, as {@code SecretWaypointsRenderer} does). */
    public float[] highlightRgb() {
        return new float[] {((color >> 16) & 0xFF) / 255f, ((color >> 8) & 0xFF) / 255f, (color & 0xFF) / 255f};
    }

    /** Loads, then tells FeatureBits a gated setting may have changed (profile apply reloads every config). */
    public static void load() {
        load0();
        com.killer560.hub.util.FeatureBits.changed();
    }

    /** The stored switch alone (no Skyblock Only gate): a FeatureBits gate. */
    public boolean isHighlightBlocksRaw() {
        return highlightBlocks;
    }

    private static void load0() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new EtherwarpWaypointsConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            EtherwarpWaypointsConfig cfg = new EtherwarpWaypointsConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", cfg.enabled);
            cfg.highlightBlocks = ConfigJson.getBool(obj, "highlightBlocks", cfg.highlightBlocks);
            cfg.style = ConfigJson.getEnum(obj, "style", Style.class, cfg.style);
            cfg.throughWalls = ConfigJson.getBool(obj, "throughWalls", cfg.throughWalls);
            cfg.preciseOutline = ConfigJson.getBool(obj, "preciseOutline", cfg.preciseOutline);
            cfg.numbered = ConfigJson.getBool(obj, "numbered", cfg.numbered);
            cfg.highlightDistance = Math.max(8.0, Math.min(128.0,
                    ConfigJson.getDouble(obj, "highlightDistance", cfg.highlightDistance)));
            cfg.setLineWidth(ConfigJson.getFloat(obj, "lineWidth", 2f));
            cfg.set = ConfigJson.getEnum(obj, "set", WaypointSet.class, null);
            if (obj.has("color")) {
                cfg.color = ConfigJson.getInt(obj, "color", cfg.color);
            } else {
                // Older files stored the color as a bare "RRGGBB"/"AARRGGBB" hex string ("highlightColorHex"): read it once so a
                // saved color is not swapped for the new default; the picker only writes the new "color" key.
                String legacy = ConfigJson.getString(obj, "highlightColorHex", null);
                if (legacy != null) {
                    try {
                        long parsed = Long.parseLong(legacy.replace("#", ""), 16);
                        cfg.color = parsed <= 0xFFFFFFL ? (int) (0xFF000000L | parsed) : (int) parsed;
                    } catch (NumberFormatException ignored) {
                        // fall through with the new default
                    }
                }
            }
            instance = cfg;
        } catch (Exception e) {
            instance = new EtherwarpWaypointsConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("highlightBlocks", highlightBlocks);
        obj.addProperty("style", style.name());
        obj.addProperty("color", color);
        obj.addProperty("throughWalls", throughWalls);
        obj.addProperty("preciseOutline", preciseOutline);
        obj.addProperty("highlightDistance", highlightDistance);
        obj.addProperty("numbered", numbered);
        obj.addProperty("lineWidth", lineWidth);
        obj.addProperty("set", getSet().name());
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() {
        return enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
