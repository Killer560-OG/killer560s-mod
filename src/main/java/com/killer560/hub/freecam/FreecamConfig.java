package com.killer560.hub.freecam;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Persisted Freecam settings - see {@link FreecamFeature}. Off by default. */
public final class FreecamConfig {

    public static final float MIN_SPEED = 1f;
    /** Vanilla spectator flight (flying speed 0.05) and the top of its wheel (0.2), in blocks per second. */
    public static final float DEFAULT_SPEED = 10.9f;
    public static final float MAX_SPEED = 43.6f;

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-freecam.json");

    private static FreecamConfig instance;

    private boolean enabled = false;
    private float speed = DEFAULT_SPEED;
    private boolean passThroughBlocks = false;
    private boolean startAtPlayer = true;
    private boolean scrollSpeed = false;

    private FreecamConfig() {
    }

    public static FreecamConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        FreecamConfig cfg = new FreecamConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", cfg.enabled);
            cfg.setSpeed(ConfigJson.getFloat(obj, "flySpeed", cfg.speed));
            cfg.passThroughBlocks = ConfigJson.getBool(obj, "passThroughBlocks", cfg.passThroughBlocks);
            cfg.startAtPlayer = ConfigJson.getBool(obj, "startAtPlayer", cfg.startAtPlayer);
            cfg.scrollSpeed = ConfigJson.getBool(obj, "scrollSpeed", cfg.scrollSpeed);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("flySpeed", speed);
        obj.addProperty("passThroughBlocks", passThroughBlocks);
        obj.addProperty("startAtPlayer", startAtPlayer);
        obj.addProperty("scrollSpeed", scrollSpeed);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** Camera speed in blocks per second. */
    public float getSpeed() {
        return speed;
    }

    public void setSpeed(float speed) {
        this.speed = Math.max(MIN_SPEED, Math.min(MAX_SPEED, Math.round(speed * 10f) / 10f));
    }

    public boolean isPassThroughBlocks() {
        return passThroughBlocks;
    }

    public void setPassThroughBlocks(boolean passThroughBlocks) {
        this.passThroughBlocks = passThroughBlocks;
    }

    /** True: every start puts the camera at the player's eyes. False: it resumes where it was left. */
    public boolean isStartAtPlayer() {
        return startAtPlayer;
    }

    public void setStartAtPlayer(boolean startAtPlayer) {
        this.startAtPlayer = startAtPlayer;
    }

    public boolean isScrollSpeed() {
        return scrollSpeed;
    }

    public void setScrollSpeed(boolean scrollSpeed) {
        this.scrollSpeed = scrollSpeed;
    }
}
