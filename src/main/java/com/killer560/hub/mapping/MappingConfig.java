package com.killer560.hub.mapping;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Map Extras settings. Only the Extra Info Overlay is left: it draws score, secrets for S+, crypts, deaths
 *  and bonus kills under the Dungeon Map HUD ({@code LiveMapHudElement}) from the Score Calculator's
 *  tracking, which runs for it with Score Calculator off. Old keys of removed placeholders are ignored. */
public final class MappingConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-mapping.json");

    private static MappingConfig instance;

    private boolean enabled = false;
    private boolean extraInfoEnabled = false;
    /** Extra Info Scale: the overlay's text size against its usual size. 0.5 to 2, 1 by default. */
    public static final float MIN_EXTRA_INFO_SCALE = 0.5f;
    public static final float MAX_EXTRA_INFO_SCALE = 2f;
    /** Displayed 1.0x is the largest size at which the info strip still fits two rows at the default map (width 128,
     *  text half size, room 124): the widest row "Score: 302 (S+)   Deaths: 99   M | P | B" is 192 font units, so the
     *  cap is 124 / (192 * 0.5) = 1.29, floored to a 0.05 step. A smaller Room Size leaves less room and may need a third row. */
    public static final float EXTRA_INFO_BASE = 1.25f;
    private float extraInfoScale = 1f;

    private MappingConfig() {
    }

    public static MappingConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new MappingConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            MappingConfig cfg = new MappingConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.extraInfoEnabled = ConfigJson.getBool(obj, "extraInfoEnabled", false);
            float v = ConfigJson.getFloat(obj, "extraInfoScale", 1f);
            // Files from before the base change stored the old multiplier: keep their on-screen size, once.
            cfg.setExtraInfoScale(ConfigJson.getBool(obj, "extraInfoScaleV2", false) ? v : v / EXTRA_INFO_BASE);
            instance = cfg;
        } catch (Exception e) {
            instance = new MappingConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("extraInfoEnabled", extraInfoEnabled);
        obj.addProperty("extraInfoScale", extraInfoScale);
        obj.addProperty("extraInfoScaleV2", true);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Master toggle; no longer gates anything. The "Dump Held Map Now" button/command works regardless (explicit one-shot action). */
    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isExtraInfoEnabled() { return extraInfoEnabled; }

    public void setExtraInfoEnabled(boolean extraInfoEnabled) { this.extraInfoEnabled = extraInfoEnabled; }

    public float getExtraInfoScale() { return extraInfoScale; }

    public void setExtraInfoScale(float v) {
        this.extraInfoScale = Float.isNaN(v) ? 1f : Math.max(MIN_EXTRA_INFO_SCALE, Math.min(MAX_EXTRA_INFO_SCALE, v));
    }
}
