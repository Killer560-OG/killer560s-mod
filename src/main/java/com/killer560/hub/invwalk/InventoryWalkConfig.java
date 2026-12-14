package com.killer560.hub.invwalk;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Persisted Inventory Walk settings - see {@link InventoryWalkFeature}. Off by default, like every new feature. */
public final class InventoryWalkConfig {

    /** How the Look Key works. */
    public enum LookMode {
        /** Look while the key is held. */
        HOLD("Hold"),
        /** One press starts looking, the next stops; closing the inventory stops it too. */
        TOGGLE("Toggle");

        public final String label;

        LookMode(String label) {
            this.label = label;
        }
    }

    public static final int MAX_PAUSE_TICKS = 20;
    public static final int MIN_ARROW_TURN_SPEED = 30;
    public static final int MAX_ARROW_TURN_SPEED = 720;

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-invwalk.json");

    private static InventoryWalkConfig instance;

    private boolean enabled = false;
    private boolean jump = true;
    private boolean sprint = true;
    /** Ticks the movement keys are let go after a slot click (0 = never). */
    private int pauseAfterClickTicks = 0;
    /** Hold a click made while walking until a tick with no movement keys and no sprint has reached the server. */
    private boolean stopToClick = true;
    /** While held with the inventory open, the mouse turns his view instead of moving the cursor (KeyUtil code, NONE = off). */
    private int lookKeyCode = com.killer560.hub.util.KeyUtil.NONE;
    private LookMode lookMode = LookMode.HOLD;
    /** Arrow Keys Turn: with the inventory open the arrow keys turn his view, at this many degrees a second. */
    private boolean arrowTurn = false;
    private int arrowTurnSpeed = 180;

    private InventoryWalkConfig() {
    }

    public static InventoryWalkConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        InventoryWalkConfig cfg = new InventoryWalkConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", cfg.enabled);
            cfg.jump = ConfigJson.getBool(obj, "jump", cfg.jump);
            cfg.sprint = ConfigJson.getBool(obj, "sprint", cfg.sprint);
            cfg.setPauseAfterClickTicks(ConfigJson.getInt(obj, "pauseAfterClickTicks", cfg.pauseAfterClickTicks));
            cfg.stopToClick = ConfigJson.getBool(obj, "stopToClick", cfg.stopToClick);
            cfg.lookKeyCode = com.killer560.hub.util.KeyUtil.sanitizeBind(ConfigJson.getInt(obj, "lookKeyCode", cfg.lookKeyCode));
            cfg.lookMode = ConfigJson.getEnum(obj, "lookMode", LookMode.class, cfg.lookMode);
            cfg.arrowTurn = ConfigJson.getBool(obj, "arrowTurn", cfg.arrowTurn);
            cfg.setArrowTurnSpeed(ConfigJson.getInt(obj, "arrowTurnSpeed", cfg.arrowTurnSpeed));
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("jump", jump);
        obj.addProperty("sprint", sprint);
        obj.addProperty("pauseAfterClickTicks", pauseAfterClickTicks);
        obj.addProperty("stopToClick", stopToClick);
        obj.addProperty("lookKeyCode", lookKeyCode);
        obj.addProperty("lookMode", lookMode.name());
        obj.addProperty("arrowTurn", arrowTurn);
        obj.addProperty("arrowTurnSpeed", arrowTurnSpeed);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isArrowTurn() {
        return arrowTurn;
    }

    public void setArrowTurn(boolean on) {
        this.arrowTurn = on;
    }

    public int getArrowTurnSpeed() {
        return arrowTurnSpeed;
    }

    public void setArrowTurnSpeed(int degreesPerSecond) {
        this.arrowTurnSpeed = Math.max(MIN_ARROW_TURN_SPEED, Math.min(MAX_ARROW_TURN_SPEED, degreesPerSecond));
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isJump() {
        return jump;
    }

    public void setJump(boolean jump) {
        this.jump = jump;
    }

    public boolean isSprint() {
        return sprint;
    }

    public void setSprint(boolean sprint) {
        this.sprint = sprint;
    }

    public int getPauseAfterClickTicks() {
        return pauseAfterClickTicks;
    }

    public void setPauseAfterClickTicks(int ticks) {
        this.pauseAfterClickTicks = Math.max(0, Math.min(MAX_PAUSE_TICKS, ticks));
    }

    public boolean isStopToClick() {
        return stopToClick;
    }

    public void setStopToClick(boolean stopToClick) {
        this.stopToClick = stopToClick;
    }

    public int getLookKeyCode() {
        return lookKeyCode;
    }

    public void setLookKeyCode(int code) {
        this.lookKeyCode = code;
    }

    public LookMode getLookMode() {
        return lookMode;
    }

    public void setLookMode(LookMode mode) {
        this.lookMode = mode == null ? LookMode.HOLD : mode;
    }
}
