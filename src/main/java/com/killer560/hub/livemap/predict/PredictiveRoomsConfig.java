package com.killer560.hub.livemap.predict;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/**
 * Predictive Rooms (name a room from what was seen of it, {@link RoomPredictor}) and Special Room Guess (an unopened
 * one-tile room is split-colored with the special rooms it can still be). Both ship ON, in both builds. Predict Unseen
 * Rooms (the rooms the map has not shown, guessed by {@link LayoutGuesser}) ships OFF.
 */
public final class PredictiveRoomsConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-livemap-predict.json");

    private static PredictiveRoomsConfig instance;

    private boolean enabled = true;
    private boolean specialGuess = true;
    private boolean layoutGuess = false;

    private PredictiveRoomsConfig() {
    }

    public static PredictiveRoomsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        PredictiveRoomsConfig cfg = new PredictiveRoomsConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", cfg.enabled);
            cfg.specialGuess = ConfigJson.getBool(obj, "specialGuess", cfg.specialGuess);
            cfg.layoutGuess = ConfigJson.getBool(obj, "layoutGuess", cfg.layoutGuess);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("specialGuess", specialGuess);
        obj.addProperty("layoutGuess", layoutGuess);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() {
        return enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isEnabledRaw() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isSpecialGuess() {
        return specialGuess && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isSpecialGuessRaw() {
        return specialGuess;
    }

    public void setSpecialGuess(boolean specialGuess) {
        this.specialGuess = specialGuess;
    }

    public boolean isLayoutGuess() {
        return layoutGuess && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isLayoutGuessRaw() {
        return layoutGuess;
    }

    public void setLayoutGuess(boolean layoutGuess) {
        this.layoutGuess = layoutGuess;
    }

    /** Whether either half wants the held map read. */
    public boolean isAnyOn() {
        return isEnabled() || isSpecialGuess();
    }
}
