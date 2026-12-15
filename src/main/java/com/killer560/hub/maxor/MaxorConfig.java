package com.killer560.hub.maxor;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.SkyblockGate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persisted Maxor's Crystals settings - {@code killer560smod-maxor.json}. Everything ships OFF. Reloaded by
 * {@code ProfileManager.reloadAllConfigs()}; feature getters AND {@link SkyblockGate#allows()}.
 * <p>
 * {@code bestPlaceMs} is state, not a setting: the personal best for "picked up -> placed".
 */
public final class MaxorConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-maxor.json");

    /** Cyan ("&b") crystal spawn timer text. */
    public static final int DEFAULT_HIGHLIGHT_COLOR = 0xFF55FFFF;

    /** Aggro Sphere: red when someone else is closest to Maxor, green (the margin to the 2nd closest) when you are. */
    public static final int DEFAULT_AGGRO_COLOR = 0xFFFF5555;
    public static final int DEFAULT_AGGRO_SELF_COLOR = 0xFF55FF55;

    private static MaxorConfig instance;

    private boolean spawnTimer = false;
    private boolean placeTimer = false;
    private boolean placeAlert = false;
    private boolean activeCounter = false;
    private boolean highlight = false;
    private boolean highlightFilled = false;
    private boolean highlightOutlined = true;
    private int highlightColor = DEFAULT_HIGHLIGHT_COLOR;
    private boolean aggroSphere = false;
    private boolean aggroTheme = true;
    private int aggroColor = DEFAULT_AGGRO_COLOR;
    private int aggroSelfColor = DEFAULT_AGGRO_SELF_COLOR;
    private boolean aggroThroughWalls = false;
    /** 0 = no personal best yet. */
    private long bestPlaceMs = 0L;

    private MaxorConfig() {
    }

    public static MaxorConfig getInstance() {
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
        MaxorConfig cfg = new MaxorConfig();
        JsonObject obj = null;
        if (Files.exists(CONFIG_PATH)) {
            try {
                obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Exception e) {
                obj = null;
            }
        }
        if (obj != null) {
            // The old "Maxor's Crystals as a whole" switch is gone: a file saved with it OFF loads every part OFF; the key is not written back.
            boolean legacyWholeOff = obj.has("maxorCrystalsEnabled") && !ConfigJson.getBool(obj, "maxorCrystalsEnabled", true);
            cfg.spawnTimer = ConfigJson.getBool(obj, "spawnTimer", false);
            cfg.placeTimer = ConfigJson.getBool(obj, "placeTimer", false);
            cfg.placeAlert = ConfigJson.getBool(obj, "placeAlert", false);
            cfg.activeCounter = ConfigJson.getBool(obj, "activeCounter", false);
            cfg.highlight = ConfigJson.getBool(obj, "highlight", false);
            if (legacyWholeOff) {
                cfg.spawnTimer = false;
                cfg.placeTimer = false;
                cfg.placeAlert = false;
                cfg.activeCounter = false;
                cfg.highlight = false;
            }
            cfg.highlightFilled = ConfigJson.getBool(obj, "highlightFilled", false);
            cfg.highlightOutlined = ConfigJson.getBool(obj, "highlightOutlined", true);
            cfg.highlightColor = ConfigJson.getInt(obj, "highlightColor", DEFAULT_HIGHLIGHT_COLOR);
            cfg.aggroSphere = ConfigJson.getBool(obj, "aggroSphere", false);
            cfg.aggroTheme = ConfigJson.getBool(obj, "aggroTheme", true);
            cfg.aggroColor = ConfigJson.getInt(obj, "aggroColor", DEFAULT_AGGRO_COLOR);
            cfg.aggroSelfColor = ConfigJson.getInt(obj, "aggroSelfColor", DEFAULT_AGGRO_SELF_COLOR);
            cfg.aggroThroughWalls = ConfigJson.getBool(obj, "aggroThroughWalls", false);
            cfg.bestPlaceMs = Math.max(0L, ConfigJson.getLong(obj, "bestPlaceMs", 0L));
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("spawnTimer", spawnTimer);
        obj.addProperty("placeTimer", placeTimer);
        obj.addProperty("placeAlert", placeAlert);
        obj.addProperty("activeCounter", activeCounter);
        obj.addProperty("highlight", highlight);
        obj.addProperty("highlightFilled", highlightFilled);
        obj.addProperty("highlightOutlined", highlightOutlined);
        obj.addProperty("highlightColor", highlightColor);
        obj.addProperty("aggroSphere", aggroSphere);
        obj.addProperty("aggroTheme", aggroTheme);
        obj.addProperty("aggroColor", aggroColor);
        obj.addProperty("aggroSelfColor", aggroSelfColor);
        obj.addProperty("aggroThroughWalls", aggroThroughWalls);
        obj.addProperty("bestPlaceMs", bestPlaceMs);
        ConfigJson.write(CONFIG_PATH, obj);
    }


    public boolean isSpawnTimerEnabled() { return spawnTimer && SkyblockGate.allows(); }
    public boolean getSpawnTimerRaw() { return spawnTimer; }
    public void setSpawnTimer(boolean v) { spawnTimer = v; }

    public boolean isPlaceTimerEnabled() { return placeTimer && SkyblockGate.allows(); }
    public boolean getPlaceTimerRaw() { return placeTimer; }
    public void setPlaceTimer(boolean v) { placeTimer = v; }

    public boolean isPlaceAlertEnabled() { return placeAlert && SkyblockGate.allows(); }
    public boolean getPlaceAlertRaw() { return placeAlert; }
    public void setPlaceAlert(boolean v) { placeAlert = v; }

    public boolean isActiveCounterEnabled() { return activeCounter && SkyblockGate.allows(); }
    public boolean getActiveCounterRaw() { return activeCounter; }
    public void setActiveCounter(boolean v) { activeCounter = v; }

    public boolean isHighlightEnabled() { return highlight && SkyblockGate.allows(); }
    public boolean getHighlightRaw() { return highlight; }
    public void setHighlight(boolean v) { highlight = v; com.killer560.hub.util.FeatureBits.changed(); }

    public boolean isHighlightFilled() { return highlightFilled; }
    public void setHighlightFilled(boolean v) { highlightFilled = v; }
    public com.killer560.hub.util.BoxStyle getHighlightStyle() { return com.killer560.hub.util.BoxStyle.of(highlightFilled, highlightOutlined); }
    public void setHighlightStyle(com.killer560.hub.util.BoxStyle s) { highlightFilled = s.fill(); highlightOutlined = s.outline(); }


    public int getHighlightColor() { return highlightColor; }
    public void setHighlightColor(int v) { highlightColor = v; }

    public boolean isAggroSphereEnabled() { return aggroSphere && SkyblockGate.allows(); }
    public boolean getAggroSphereRaw() { return aggroSphere; }
    public void setAggroSphere(boolean v) { aggroSphere = v; com.killer560.hub.util.FeatureBits.changed(); }

    public boolean isAggroTheme() { return aggroTheme; }
    public void setAggroTheme(boolean v) { aggroTheme = v; }

    public int getAggroColor() { return aggroColor; }
    public void setAggroColor(int v) { aggroColor = v; aggroTheme = false; }

    public int getAggroSelfColor() { return aggroSelfColor; }
    public void setAggroSelfColor(int v) { aggroSelfColor = v; }

    public boolean isAggroThroughWalls() { return aggroThroughWalls; }
    public void setAggroThroughWalls(boolean v) { aggroThroughWalls = v; }

    public long getBestPlaceMs() { return bestPlaceMs; }

    public void setBestPlaceMs(long v) { bestPlaceMs = Math.max(0L, v); }
}
