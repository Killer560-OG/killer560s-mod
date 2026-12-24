package com.killer560.hub.chestvalue;

import com.google.gson.JsonObject;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Persisted "Trade Total" settings - see {@link TradeTotal}. Ships disabled. Visual only. */
public final class TradeTotalConfig {

    public static final int MIN_PERCENT = 50, MAX_PERCENT = 100;

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-tradetotal.json");

    private static final BoolFields<TradeTotalConfig> SWITCHES = new BoolFields<TradeTotalConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("difference", true, c -> c.difference, (c, v) -> c.difference = v)
            .add("dealRating", false, c -> c.dealRating, (c, v) -> c.dealRating = v)
            .add("lowballValue", false, c -> c.lowballValue, (c, v) -> c.lowballValue = v)
            .add("itemValues", false, c -> c.itemValues, (c, v) -> c.itemValues = v)
            .add("partnerInfo", false, c -> c.partnerInfo, (c, v) -> c.partnerInfo = v);

    private static TradeTotalConfig instance;
    private static int version;

    private boolean enabled = false;
    private boolean difference = true;
    private boolean dealRating = false;
    private boolean lowballValue = false;
    private boolean itemValues = false;
    private boolean partnerInfo = false;
    private int lowballPercent = 85;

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
            cfg.lowballPercent = clamp(ConfigJson.getInt(obj, "lowballPercent", 85));
        }
        instance = cfg;
        version++;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        SWITCHES.save(this, obj);
        obj.addProperty("lowballPercent", lowballPercent);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    private static int clamp(int v) {
        return Math.max(MIN_PERCENT, Math.min(MAX_PERCENT, v));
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

    public boolean isDealRating() {
        return dealRating;
    }

    public void setDealRating(boolean v) {
        dealRating = v;
        version++;
    }

    /** Deal Rating counts items by the Lowball Calculator's Value From instead of Est. Item Value (never without that module). */
    public boolean isLowballValue() {
        return lowballValue && Modules.installed("lowball");
    }

    public void setLowballValue(boolean v) {
        lowballValue = v;
        version++;
    }

    public boolean isItemValues() {
        return itemValues;
    }

    public void setItemValues(boolean v) {
        itemValues = v;
        version++;
    }

    public boolean isPartnerInfo() {
        return partnerInfo;
    }

    public void setPartnerInfo(boolean v) {
        partnerInfo = v;
        version++;
    }

    /** At or under this percent of the value you get, what you give reads as a lowball. */
    public int getLowballPercent() {
        return lowballPercent;
    }

    public void setLowballPercent(int v) {
        lowballPercent = clamp(v);
        version++;
    }
}
