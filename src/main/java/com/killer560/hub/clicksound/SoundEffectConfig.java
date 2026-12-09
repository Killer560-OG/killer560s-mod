package com.killer560.hub.clicksound;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;
import org.slf4j.Logger;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The Sound Effects tab's settings: a master switch and, per {@link SoundEffect}, which sound replaces the game's
 * (Default = the game's own). Stored as {@code killer560smod-sound-effects.json}; an old file's per-row "on" is folded in
 * on load (a row that was off becomes Default, the master starts on when any row was on).
 */
public final class SoundEffectConfig {

    private static final Logger LOGGER = ModLog.get("killer560smod-soundeffects");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-sound-effects.json");

    private static SoundEffectConfig instance;

    /** Indexed by {@link SoundEffect#ordinal()}: the game's sounds are checked on every play, so no boxing or iterators. */
    private final String[] choice = new String[SoundEffect.values().length];
    /** Per effect loudness, 0..{@link #MAX_VOLUME} (1.0 = the game sound's own volume); an old file has none = 1.0. */
    private final float[] volume = new float[choice.length];
    public static final float MAX_VOLUME = 2.0f;
    private boolean enabled;
    private boolean anyOn;

    private SoundEffectConfig() {
        for (int i = 0; i < choice.length; i++) {
            choice[i] = ClickSounds.DEFAULT_ID;
            volume[i] = 1.0f;
        }
    }

    public static SoundEffectConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        SoundEffectConfig cfg = new SoundEffectConfig();
        if (Files.exists(CONFIG_PATH)) {
            try {
                JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                boolean legacyOn = false;
                for (SoundEffect e : SoundEffect.values()) {
                    if (obj.has(e.key) && obj.get(e.key).isJsonObject()) {
                        JsonObject row = obj.getAsJsonObject(e.key);
                        boolean rowOn = row.has("on") && row.get("on").getAsBoolean();
                        legacyOn |= rowOn;
                        cfg.setChoice(e, rowOn && row.has("choice") ? row.get("choice").getAsString() : null);
                        cfg.setVolume(e, com.killer560.hub.util.ConfigJson.getFloat(row, "volume", 1.0f));
                    }
                }
                cfg.setEnabled(obj.has("enabled") ? obj.get("enabled").getAsBoolean() : legacyOn);
            } catch (Exception e) {
                LOGGER.warn("[SoundEffects] could not read {}, using the defaults", CONFIG_PATH, e);
                cfg = new SoundEffectConfig();
            }
        }
        instance = cfg;
    }

    public void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            JsonObject obj = new JsonObject();
            obj.addProperty("enabled", enabled);
            for (SoundEffect e : SoundEffect.values()) {
                JsonObject row = new JsonObject();
                row.addProperty("on", !ClickSounds.DEFAULT_ID.equals(choice[e.ordinal()]));
                row.addProperty("choice", choice[e.ordinal()]);
                row.addProperty("volume", volume[e.ordinal()]);
                obj.add(e.key, row);
            }
            Files.writeString(CONFIG_PATH, GSON.toJson(obj), StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[SoundEffects] could not save {}", CONFIG_PATH, e);
        }
    }

    private static String clean(String id) {
        return id == null || id.isBlank() ? ClickSounds.DEFAULT_ID : id.trim();
    }

    /** True while the master switch is on and at least one effect has a sound: the game's sounds are checked only then. */
    public boolean anyOn() {
        return anyOn;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean value) {
        enabled = value;
        refresh();
    }

    private void refresh() {
        boolean any = false;
        for (String c : choice) {
            any |= !ClickSounds.DEFAULT_ID.equals(c);
        }
        anyOn = enabled && any;
    }

    public String getChoice(SoundEffect e) {
        return choice[e.ordinal()];
    }

    public void setChoice(SoundEffect e, String id) {
        choice[e.ordinal()] = clean(id);
        refresh();
    }

    public float getVolume(SoundEffect e) {
        return volume[e.ordinal()];
    }

    public void setVolume(SoundEffect e, float v) {
        volume[e.ordinal()] = Float.isNaN(v) ? 1.0f : Math.round(Math.max(0f, Math.min(MAX_VOLUME, v)) * 20) / 20f;
    }
}
