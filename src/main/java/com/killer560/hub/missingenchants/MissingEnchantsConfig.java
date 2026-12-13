package com.killer560.hub.missingenchants;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.Keys;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.SkyblockGate;

import java.nio.file.Path;

/** Missing Enchants settings, {@code killer560smod-missingenchants.json}: the switch (ships OFF), the Show Key and Show Enchants Below Max Level (OFF). */
public final class MissingEnchantsConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-missingenchants.json");
    private static MissingEnchantsConfig instance;

    private boolean enabled = false;
    private boolean belowMax = false;
    private int keyCode = Keys.LEFT_SHIFT;

    private static final BoolFields<MissingEnchantsConfig> BOOLS = new BoolFields<MissingEnchantsConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("belowMax", false, c -> c.belowMax, (c, v) -> c.belowMax = v);

    private MissingEnchantsConfig() {
    }

    public static MissingEnchantsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        MissingEnchantsConfig cfg = new MissingEnchantsConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            BOOLS.load(cfg, obj);
            if (obj.has("keyCode")) {
                cfg.setKeyCode(obj.get("keyCode").getAsInt());
            }
        }
        instance = cfg;
        MissingEnchantsFeature.clearCache();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        BOOLS.save(this, obj);
        obj.addProperty("keyCode", keyCode);
        ConfigJson.write(CONFIG_PATH, obj);
        MissingEnchantsFeature.clearCache();
    }

    public boolean isEnabled() { return enabled && SkyblockGate.allows(); }

    public boolean getEnabledRaw() { return enabled; }

    public void setEnabled(boolean v) { enabled = v; }

    public boolean isBelowMax() { return belowMax; }

    public void setBelowMax(boolean v) { belowMax = v; }

    /** The Show Key; {@link Keys#LEFT_SHIFT} stands for either Shift, {@link KeyUtil#NONE} for no key (always shown). */
    public int getKeyCode() { return keyCode; }

    public void setKeyCode(int v) { keyCode = v == Keys.RIGHT_SHIFT ? Keys.LEFT_SHIFT : KeyUtil.sanitizeBind(v); }
}
