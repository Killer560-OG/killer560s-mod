package com.killer560.hub.freecam;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Persisted Freecam settings - see {@link FreecamFeature}. Off by default. */
public final class FreecamConfig {

    public static final int MIN_SPEED = 1;
    /** Vanilla spectator flight (10.9 blocks/s); 100 is the top of its wheel (43.6). */
    public static final int DEFAULT_SPEED = 25;
    public static final int MAX_SPEED = 100;
    private static final float BLOCKS_PER_STEP = 0.436f;

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-freecam.json");

    private static FreecamConfig instance;

    private boolean enabled = false;
    private int speed = DEFAULT_SPEED;
    private boolean smooth = false;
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
            // "flySpeed" is the older save, in blocks per second.
            float old = ConfigJson.getFloat(obj, "flySpeed", cfg.speed * BLOCKS_PER_STEP);
            cfg.setSpeed(Math.round(ConfigJson.getFloat(obj, "speedLevel", old / BLOCKS_PER_STEP)));
            cfg.smooth = ConfigJson.getBool(obj, "smooth", cfg.smooth);
            cfg.passThroughBlocks = ConfigJson.getBool(obj, "passThroughBlocks", cfg.passThroughBlocks);
            cfg.startAtPlayer = ConfigJson.getBool(obj, "startAtPlayer", cfg.startAtPlayer);
            cfg.scrollSpeed = ConfigJson.getBool(obj, "scrollSpeed", cfg.scrollSpeed);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("speedLevel", speed);
        obj.addProperty("smooth", smooth);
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

    /** Camera speed, {@value #MIN_SPEED}..{@value #MAX_SPEED}. */
    public int getSpeed() {
        return speed;
    }

    public void setSpeed(int speed) {
        this.speed = Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed));
    }

    public float blocksPerSecond() {
        return speed * BLOCKS_PER_STEP;
    }

    /** True: the camera glides to a stop. False: it stops when the key is let go. */
    public boolean isSmooth() {
        return smooth;
    }

    public void setSmooth(boolean smooth) {
        this.smooth = smooth;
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
