package com.killer560.hub.dungeoninfo;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted settings for the Secrets HUD (see {@link DungeonInfoFeature}), which shows only the room's secrets collected / total.
 *  Everything ships off by default. */
public final class DungeonInfoConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-dungeoninfo.json");

    private static DungeonInfoConfig instance;

    private boolean secretsHudEnabled = false;
    /** The HUD line's color. */
    public static final int DEFAULT_TEXT_COLOR = 0xFFFFFFFF;
    private int textColor = DEFAULT_TEXT_COLOR;

    private DungeonInfoConfig() {
    }

    public static DungeonInfoConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new DungeonInfoConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            DungeonInfoConfig cfg = new DungeonInfoConfig();
            cfg.secretsHudEnabled = ConfigJson.getBool(obj, "secretsHudEnabled", cfg.secretsHudEnabled);
            cfg.textColor = ConfigJson.getInt(obj, "textColor", cfg.textColor);
            instance = cfg;
        } catch (Exception e) {
            instance = new DungeonInfoConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("secretsHudEnabled", secretsHudEnabled);
        obj.addProperty("textColor", textColor);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isSecretsHudEnabled() {
        return secretsHudEnabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setSecretsHudEnabled(boolean secretsHudEnabled) {
        this.secretsHudEnabled = secretsHudEnabled;
    }

    /** ARGB of the HUD text; a picked color with no alpha at all is drawn opaque. */
    public int getTextColor() {
        return textColor;
    }

    public void setTextColor(int argb) {
        textColor = argb;
    }
}
