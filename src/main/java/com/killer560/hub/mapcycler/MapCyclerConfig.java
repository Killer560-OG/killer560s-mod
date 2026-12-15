package com.killer560.hub.mapcycler;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.NoLimit;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Map Cycler settings ({@link MapCyclerFeature}, roomcycle-1118). Cheat build only; the switch is ON only while cycling and always loads OFF. */
public final class MapCyclerConfig {

    public static final Path CONFIG_PATH = ModPaths.config("killer560smod-mapcycler.json");

    public static final int MIN_ROOMS = 1;
    public static final int MAX_ROOMS = 10;
    /** Hypixel makes no new instance for 30 s after the last one (CreationCooldownFeature.COOLDOWN_MS). */
    public static final int MAX_REROLLS_CAP = 100;
    /** Keep Chance: 100 keeps only proven maps; below 50 a guess would be wrong more often than right. */
    public static final int MIN_KEEP_CHANCE = 50;
    public static final int MAX_KEEP_CHANCE = 100;
    public static final int DEFAULT_KEEP_CHANCE = 90;

    private static MapCyclerConfig instance;

    private boolean enabled = false;
    private int maxRooms = 5;
    private int maxRerolls = 20;
    private int keepChance = DEFAULT_KEEP_CHANCE;
    private boolean showHud = false;
    private boolean hudGreenOnly = false;
    private boolean autoEnable = false;

    private MapCyclerConfig() {
    }

    public static MapCyclerConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        MapCyclerConfig cfg = new MapCyclerConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.maxRooms = clamp(ConfigJson.getInt(obj, "maxRooms", 5), MIN_ROOMS, MAX_ROOMS);
            cfg.maxRerolls = NoLimit.of(ConfigJson.getInt(obj, "maxRerolls", 20), MAX_REROLLS_CAP);
            cfg.keepChance = clamp(ConfigJson.getInt(obj, "keepChance", DEFAULT_KEEP_CHANCE), MIN_KEEP_CHANCE, MAX_KEEP_CHANCE);
            cfg.showHud = ConfigJson.getBool(obj, "showHud", false);
            cfg.hudGreenOnly = ConfigJson.getBool(obj, "hudGreenOnly", false);
            cfg.autoEnable = ConfigJson.getBool(obj, "autoEnable", false);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("maxRooms", maxRooms);
        obj.addProperty("maxRerolls", maxRerolls);
        obj.addProperty("keepChance", keepChance);
        obj.addProperty("showHud", showHud);
        obj.addProperty("hudGreenOnly", hudGreenOnly);
        obj.addProperty("autoEnable", autoEnable);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** The switch: only in the cheat build. */
    public boolean isEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && enabled;
    }

    public boolean isEnabledRaw() {
        return enabled;
    }

    /** ON is cycling ({@link MapCyclerFeature#begin}); it turns itself OFF with a map found. A saved ON loads OFF: nothing cycles at boot. */
    public void setEnabled(boolean value) {
        if (value == enabled) {
            return;
        }
        enabled = value;
        if (value) {
            MapCyclerFeature.begin();
        } else {
            MapCyclerFeature.stop("Stopped.");
        }
    }

    /** The cycle ended on its own: the switch goes OFF and is saved. */
    void finish() {
        if (enabled) {
            enabled = false;
            save();
        }
    }

    public boolean isShowHud() {
        return showHud;
    }

    public void setShowHud(boolean value) {
        showHud = value;
    }

    public boolean isHudGreenOnly() {
        return hudGreenOnly;
    }

    public void setHudGreenOnly(boolean value) {
        hudGreenOnly = value;
    }

    public boolean isAutoEnable() {
        return autoEnable;
    }

    public void setAutoEnable(boolean value) {
        autoEnable = value;
    }

    public int getMaxRooms() {
        return maxRooms;
    }

    public void setMaxRooms(int value) {
        maxRooms = clamp(value, MIN_ROOMS, MAX_ROOMS);
    }

    /** 1..{@link #MAX_REROLLS_CAP}, or {@link NoLimit#NONE}; a saved or set 0 (the old no limit) is no limit. */
    public int getMaxRerolls() {
        return maxRerolls;
    }

    public void setMaxRerolls(int value) {
        maxRerolls = NoLimit.of(value, MAX_REROLLS_CAP);
    }

    /** Percent: an unproven F7 map at least this likely to be within Max Rooms Before Blood is kept (RushOdds). */
    public int getKeepChance() {
        return keepChance;
    }

    public void setKeepChance(int value) {
        keepChance = clamp(value, MIN_KEEP_CHANCE, MAX_KEEP_CHANCE);
    }
}
