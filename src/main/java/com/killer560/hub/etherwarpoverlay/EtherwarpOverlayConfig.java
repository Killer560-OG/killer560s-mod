package com.killer560.hub.etherwarpoverlay;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Etherwarp Overlay settings (see {@link EtherwarpOverlayFeature}). Ships disabled by default. */
public final class EtherwarpOverlayConfig {

    /** How the landing box is drawn: the same three choices Simon Says / Secret Waypoints offer. */
    public enum Style {
        OUTLINE("Outline"), FILLED("Filled"), FILLED_OUTLINE("Filled+Outline");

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

    // The overlay's original colors (r/g/b 0.2/1.0/0.2 and 1.0/0.2/0.2, 0x33 = 51 = 0.2 * 255), so the picker's "Set Default" restores them exactly.
    public static final int DEFAULT_SAFE_COLOR = 0xFF33FF33;
    public static final int DEFAULT_FAILED_COLOR = 0xFFFF3333;

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-etherwarpoverlay.json");

    private static EtherwarpOverlayConfig instance;

    private boolean enabled = false;
    private boolean showWhenFailed = true;
    /** Traces the target block's exact shape instead of its box. */
    private boolean preciseOutline = false;
    public static final float MIN_LINE_WIDTH = 1f;
    public static final float MAX_LINE_WIDTH = 6f;
    private float lineWidth = 2f;
    /** Draws the box through blocks in front of it, so the whole target block shows. */
    private boolean showThroughBlocks = false;
    /** Moves the crosshair onto the spot the server's etherwarp ray meets. */
    private boolean serverCrosshair = true;
    /** A landing counts only when the settled and the hovering eye (0.05 higher) agree on the block. */
    private boolean steadyCheck = false;
    /** Says in chat why the box is red (and why a landing is unsteady). */
    private boolean explainMiss = false;
    // Defaults reproduce the pre-option look exactly (outline only, green/red) so nobody's setup changes.
    private Style style = Style.OUTLINE;
    private int safeColor = DEFAULT_SAFE_COLOR;
    private int failedColor = DEFAULT_FAILED_COLOR;

    private EtherwarpOverlayConfig() {
    }

    public static EtherwarpOverlayConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new EtherwarpOverlayConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            EtherwarpOverlayConfig cfg = new EtherwarpOverlayConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", cfg.enabled);
            cfg.showWhenFailed = ConfigJson.getBool(obj, "showWhenFailed", cfg.showWhenFailed);
            cfg.preciseOutline = ConfigJson.getBool(obj, "preciseOutline", cfg.preciseOutline);
            cfg.setLineWidth(ConfigJson.getFloat(obj, "lineWidth", cfg.lineWidth));
            cfg.showThroughBlocks = ConfigJson.getBool(obj, "showThroughBlocks", cfg.showThroughBlocks);
            cfg.serverCrosshair = ConfigJson.getBool(obj, "serverCrosshair", cfg.serverCrosshair);
            cfg.steadyCheck = ConfigJson.getBool(obj, "steadyCheck", cfg.steadyCheck);
            cfg.explainMiss = ConfigJson.getBool(obj, "explainMiss", cfg.explainMiss);
            cfg.style = ConfigJson.getEnum(obj, "style", Style.class, cfg.style);
            cfg.safeColor = ConfigJson.getInt(obj, "safeColor", cfg.safeColor);
            cfg.failedColor = ConfigJson.getInt(obj, "failedColor", cfg.failedColor);
            instance = cfg;
        } catch (Exception e) {
            instance = new EtherwarpOverlayConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("showWhenFailed", showWhenFailed);
        obj.addProperty("preciseOutline", preciseOutline);
        obj.addProperty("lineWidth", lineWidth);
        obj.addProperty("showThroughBlocks", showThroughBlocks);
        obj.addProperty("serverCrosshair", serverCrosshair);
        obj.addProperty("steadyCheck", steadyCheck);
        obj.addProperty("explainMiss", explainMiss);
        obj.addProperty("style", style.name());
        obj.addProperty("safeColor", safeColor);
        obj.addProperty("failedColor", failedColor);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() {
        return enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isShowWhenFailed() {
        return showWhenFailed;
    }

    public void setShowWhenFailed(boolean showWhenFailed) {
        this.showWhenFailed = showWhenFailed;
    }

    public boolean isServerCrosshair() {
        return serverCrosshair;
    }

    public void setServerCrosshair(boolean serverCrosshair) {
        this.serverCrosshair = serverCrosshair;
    }

    public boolean isSteadyCheck() {
        return steadyCheck;
    }

    public void setSteadyCheck(boolean steadyCheck) {
        this.steadyCheck = steadyCheck;
    }

    public boolean isExplainMiss() {
        return explainMiss;
    }

    public void setExplainMiss(boolean explainMiss) {
        this.explainMiss = explainMiss;
    }

    public boolean isShowThroughBlocks() {
        return showThroughBlocks;
    }

    public void setShowThroughBlocks(boolean showThroughBlocks) {
        this.showThroughBlocks = showThroughBlocks;
    }

    public boolean isPreciseOutline() {
        return preciseOutline;
    }

    public void setPreciseOutline(boolean preciseOutline) {
        this.preciseOutline = preciseOutline;
    }

    public float getLineWidth() {
        return lineWidth;
    }

    public void setLineWidth(float width) {
        this.lineWidth = Float.isFinite(width) ? Math.max(MIN_LINE_WIDTH, Math.min(MAX_LINE_WIDTH, width)) : 2f;
    }

    public Style getStyle() {
        return style;
    }

    public void setStyle(Style style) {
        this.style = style == null ? Style.OUTLINE : style;
    }

    public int getSafeColor() {
        return safeColor;
    }

    public void setSafeColor(int argb) {
        this.safeColor = argb;
    }

    public int getFailedColor() {
        return failedColor;
    }

    public void setFailedColor(int argb) {
        this.failedColor = argb;
    }
}
