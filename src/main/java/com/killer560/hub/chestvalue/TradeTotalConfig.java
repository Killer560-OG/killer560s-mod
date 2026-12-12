package com.killer560.hub.chestvalue;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Persisted "Trade Total" settings - see {@link TradeTotal}. Ships disabled. Visual only. */
public final class TradeTotalConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-tradetotal.json");

    private static final BoolFields<TradeTotalConfig> SWITCHES = new BoolFields<TradeTotalConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("difference", true, c -> c.difference, (c, v) -> c.difference = v);

    private static TradeTotalConfig instance;
    private static int version;

    private boolean enabled = false;
    private boolean difference = true;

    private TradeTotalConfig() {
    }

    public static TradeTotalConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        TradeTotalConfig cfg = new TradeTotalConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            SWITCHES.load(cfg, obj);
        }
        instance = cfg;
        version++;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        SWITCHES.save(this, obj);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Moves on every change, so the panel rebuilds its lines only when a setting changed. */
    static int version() {
        return version;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean v) {
        enabled = v;
        version++;
    }

    public boolean isDifference() {
        return difference;
    }

    public void setDifference(boolean v) {
        difference = v;
        version++;
    }
}
