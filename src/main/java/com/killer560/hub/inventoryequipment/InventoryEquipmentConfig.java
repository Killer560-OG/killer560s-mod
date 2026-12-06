package com.killer560.hub.inventoryequipment;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Inventory Equipment switch - see {@link InventoryEquipmentFeature}. */
public final class InventoryEquipmentConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-inventoryequipment.json");

    private static InventoryEquipmentConfig instance;

    private boolean enabled = false;

    private InventoryEquipmentConfig() {
    }

    public static InventoryEquipmentConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        InventoryEquipmentConfig cfg = new InventoryEquipmentConfig();
        if (Files.exists(CONFIG_PATH)) {
            try {
                JsonObject o = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
                cfg.enabled = ConfigJson.getBool(o, "enabled", cfg.enabled);
            } catch (Exception e) {
                ConfigJson.backupBroken(CONFIG_PATH);
                cfg = new InventoryEquipmentConfig();
            }
        }
        instance = cfg;
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** The switch with the Skyblock Only gate applied. */
    public boolean isEnabled() {
        return enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isEnabledRaw() {
        return enabled;
    }

    public void setEnabled(boolean v) {
        enabled = v;
    }
}
