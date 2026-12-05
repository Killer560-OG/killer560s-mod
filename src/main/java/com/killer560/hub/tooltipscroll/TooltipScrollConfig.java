package com.killer560.hub.tooltipscroll;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted "Scrollable Tooltips" settings - see {@link TooltipScrollFeature}. Ships disabled by default. Not gated
 *  on {@link com.killer560.hub.util.SkyblockGate}: a too-tall tooltip is a vanilla limitation, not a Skyblock one. */
public final class TooltipScrollConfig {

    public static final int MIN_LINES_PER_SCROLL = 1;
    public static final int MAX_LINES_PER_SCROLL = 10;

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-tooltipscroll.json");

    private static TooltipScrollConfig instance;

    private boolean enabled = false;
    private int linesPerScroll = 3;
    private boolean invert = false;

    private TooltipScrollConfig() {
    }

    public static TooltipScrollConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new TooltipScrollConfig();
            return;
        }
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            TooltipScrollConfig cfg = new TooltipScrollConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.linesPerScroll = clampLines(ConfigJson.getInt(obj, "linesPerScroll", 3));
            cfg.invert = ConfigJson.getBool(obj, "invert", false);
            instance = cfg;
        } catch (Exception e) {
            instance = new TooltipScrollConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("linesPerScroll", linesPerScroll);
        obj.addProperty("invert", invert);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    private static int clampLines(int v) { return Math.max(MIN_LINES_PER_SCROLL, Math.min(MAX_LINES_PER_SCROLL, v)); }

    public boolean isEnabled() { return enabled; }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public int getLinesPerScroll() { return linesPerScroll; }

    public void setLinesPerScroll(int linesPerScroll) { this.linesPerScroll = clampLines(linesPerScroll); }

    public boolean isInvert() { return invert; }

    public void setInvert(boolean invert) { this.invert = invert; }
}
