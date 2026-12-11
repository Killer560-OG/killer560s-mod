package com.killer560.hub.itemcompare;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.SkyblockGate;

import java.nio.file.Path;

/** Item Compare settings, {@code killer560smod-itemcompare.json}: the switch (ships OFF). */
public final class ItemCompareConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-itemcompare.json");
    private static ItemCompareConfig instance;

    private boolean enabled = false;

    private static final BoolFields<ItemCompareConfig> BOOLS = new BoolFields<ItemCompareConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v);

    private ItemCompareConfig() {
    }

    public static ItemCompareConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        ItemCompareConfig cfg = new ItemCompareConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            BOOLS.load(cfg, obj);
        }
        instance = cfg;
        ItemCompareFeature.clearCache();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        BOOLS.save(this, obj);
        ConfigJson.write(CONFIG_PATH, obj);
        ItemCompareFeature.clearCache();
    }

    public boolean isEnabled() { return enabled && SkyblockGate.allows(); }

    public boolean getEnabledRaw() { return enabled; }

    public void setEnabled(boolean v) { enabled = v; }
}
