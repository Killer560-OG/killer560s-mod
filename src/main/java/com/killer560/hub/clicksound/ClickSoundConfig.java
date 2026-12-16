package com.killer560.hub.clicksound;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The menu click sound: which sound a button click makes and how loud. {@code choice} is {@code "default"}, a preset
 * id or {@code "import:<file name>"} (see {@link ClickSounds}).
 */
public final class ClickSoundConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-menu-clicksound.json");

    private static ClickSoundConfig instance;

    private boolean enabled = false;
    private String choice = ClickSounds.DEFAULT_ID;
    private float volume = MIN_VOLUME;
    public static final float MIN_VOLUME = 1.0f;
    public static final float MAX_VOLUME = 5.0f;

    private ClickSoundConfig() {
    }

    public static ClickSoundConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        ClickSoundConfig cfg = new ClickSoundConfig();
        if (Files.exists(CONFIG_PATH)) {
            try {
                JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                cfg.setChoice(obj.has("choice") ? obj.get("choice").getAsString() : ClickSounds.DEFAULT_ID);
                cfg.setVolume(ConfigJson.getFloat(obj, "volume", 1.0f));
                // A file from before the switch: on when it changed the click at all.
                cfg.enabled = ConfigJson.getBool(obj, "enabled",
                        !ClickSounds.DEFAULT_ID.equals(cfg.choice) || cfg.volume > MIN_VOLUME);
            } catch (Exception ignored) {
                cfg = new ClickSoundConfig();
            }
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("choice", choice);
        obj.addProperty("volume", volume);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean v) {
        enabled = v;
    }

    public String getChoice() {
        return choice;
    }

    public void setChoice(String id) {
        choice = id == null || id.isBlank() ? ClickSounds.DEFAULT_ID : id.trim();
    }

    public float getVolume() {
        return volume;
    }

    public void setVolume(float v) {
        volume = Float.isNaN(v) ? MIN_VOLUME : Math.max(MIN_VOLUME, Math.min(MAX_VOLUME, v));
    }
}
