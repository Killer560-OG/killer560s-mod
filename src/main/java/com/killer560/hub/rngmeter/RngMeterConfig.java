package com.killer560.hub.rngmeter;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** RNG Meter settings: Bazaar pricing mode and auto-refresh interval. */
public final class RngMeterConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-rngmeter.json");

    private static RngMeterConfig instance;

    /** false = use Bazaar instant-sell price (default); true = use instant-buy price. */
    private boolean useInstantBuyPrice = false;
    private int refreshIntervalMinutes = 10;
    private boolean enabled = false;
    private boolean highlightBest = true;
    /** The best item's highlight; the default follows the menu theme. */
    public static final int DEFAULT_HIGHLIGHT_COLOR = 0xFFFFAA00;
    private int highlightColor = DEFAULT_HIGHLIGHT_COLOR;

    private RngMeterConfig() {
    }

    public static RngMeterConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new RngMeterConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            RngMeterConfig cfg = new RngMeterConfig();
            cfg.useInstantBuyPrice = ConfigJson.getBool(obj, "useInstantBuyPrice", false);
            cfg.setRefreshIntervalMinutes(ConfigJson.getInt(obj, "refreshIntervalMinutes", 10));
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.highlightBest = ConfigJson.getBool(obj, "highlightBest", true);
            cfg.setHighlightColor(ConfigJson.getInt(obj, "highlightColor", DEFAULT_HIGHLIGHT_COLOR));
            instance = cfg;
            // Old jars wrote a built-in key as "hypixelApiKey"; rewrite the file without it.
            if (obj.has("hypixelApiKey")) {
                cfg.save();
            }
        } catch (Exception e) {
            instance = new RngMeterConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("useInstantBuyPrice", useInstantBuyPrice);
        obj.addProperty("refreshIntervalMinutes", refreshIntervalMinutes);
        obj.addProperty("enabled", enabled);
        obj.addProperty("highlightBest", highlightBest);
        obj.addProperty("highlightColor", highlightColor);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isUseInstantBuyPrice() { return useInstantBuyPrice; }

    public void setUseInstantBuyPrice(boolean useInstantBuyPrice) { this.useInstantBuyPrice = useInstantBuyPrice; }

    public int getRefreshIntervalMinutes() { return refreshIntervalMinutes; }

    public void setRefreshIntervalMinutes(int refreshIntervalMinutes) {
        this.refreshIntervalMinutes = Math.max(1, refreshIntervalMinutes);
    }

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isHighlightBest() { return highlightBest; }

    public void setHighlightBest(boolean highlightBest) { this.highlightBest = highlightBest; }

    public int getHighlightColor() { return highlightColor; }

    public void setHighlightColor(int argb) { this.highlightColor = 0xFF000000 | argb; }
}
