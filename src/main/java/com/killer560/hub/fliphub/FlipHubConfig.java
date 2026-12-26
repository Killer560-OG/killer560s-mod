package com.killer560.hub.fliphub;

import com.google.gson.JsonObject;
import com.killer560.hub.ahflip.AhFlipConfig;
import com.killer560.hub.bazaaradvisor.BazaarAdvisorConfig;
import com.killer560.hub.bazaarflip.BazaarFlipConfig;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** The Flipper card's own settings: its one switch and what the Bazaar and Auction House sides share. Each side's
 *  settings stay in its own file. */
public final class FlipHubConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-fliphub.json");
    public static final int MIN_SHARE = 10;
    public static final int MAX_SHARE = 90;

    private static FlipHubConfig instance;

    /** Null until the switch is first pressed: on while any part is on, so a setup from before the card runs as it did. */
    private Boolean enabled;
    /** The Bazaar's percent of the coins both sides flip with; 0 = no split. */
    private int bazaarShare;
    private boolean ahFirst;
    private int startKeyCode = KeyUtil.NONE;
    private boolean holdScoring;
    /** 0 = off. */
    private long minProfitPerDay;
    /** 0 = no limit. */
    private int maxHoldHours;
    public static final int[] HOLD_HOURS = {0, 1, 2, 4, 8, 12, 24, 48, 72, 120, 168, 336};

    private FlipHubConfig() {
    }

    public static FlipHubConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        FlipHubConfig cfg = new FlipHubConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            cfg.enabled = o.has("enabled") ? ConfigJson.getBool(o, "enabled", false) : null;
            cfg.setBazaarShare(ConfigJson.getInt(o, "bazaarShare", 0));
            cfg.ahFirst = ConfigJson.getBool(o, "ahFirst", false);
            cfg.setStartKeyCode(ConfigJson.getInt(o, "startKeyCode", KeyUtil.NONE));
            cfg.holdScoring = ConfigJson.getBool(o, "holdScoring", false);
            cfg.setMinProfitPerDay(ConfigJson.getLong(o, "minProfitPerDay", 0L));
            cfg.setMaxHoldHours(ConfigJson.getInt(o, "maxHoldHours", 0));
        }
        instance = cfg;
    }

    public void save() {
        JsonObject o = new JsonObject();
        if (enabled != null) {
            o.addProperty("enabled", enabled);
        }
        o.addProperty("bazaarShare", bazaarShare);
        o.addProperty("ahFirst", ahFirst);
        o.addProperty("startKeyCode", startKeyCode);
        o.addProperty("holdScoring", holdScoring);
        o.addProperty("minProfitPerDay", minProfitPerDay);
        o.addProperty("maxHoldHours", maxHoldHours);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** The card's switch: every part runs only while this is on. */
    public static boolean on() {
        Boolean e = getInstance().enabled;
        return e != null ? e : anyPartOn();
    }

    private static boolean anyPartOn() {
        AhFlipConfig ah = AhFlipConfig.getInstance();
        return BazaarAdvisorConfig.getInstance().isEnabledRaw() || BazaarFlipConfig.getInstance().isEnabledRaw()
                || ah.isAdvisorEnabledRaw() || ah.isFlipperEnabledRaw() || ah.isAutoRelist();
    }

    public void setEnabled(boolean on) {
        this.enabled = on;
    }

    public int getBazaarShare() {
        return bazaarShare;
    }

    public void setBazaarShare(int percent) {
        this.bazaarShare = percent <= 0 ? 0 : Math.max(MIN_SHARE, Math.min(MAX_SHARE, percent));
    }

    public boolean isAhFirst() {
        return ahFirst;
    }

    public void setAhFirst(boolean ahFirst) {
        this.ahFirst = ahFirst;
    }

    public boolean isHoldScoring() {
        return holdScoring;
    }

    public void setHoldScoring(boolean on) {
        this.holdScoring = on;
    }

    public long getMinProfitPerDay() {
        return minProfitPerDay;
    }

    public void setMinProfitPerDay(long coins) {
        this.minProfitPerDay = Math.max(0L, Math.min(1_000_000_000L, coins));
    }

    public int getMaxHoldHours() {
        return maxHoldHours;
    }

    /** Hours both flippers hold what they bought at its cost before selling it lower (0: their own three days). */
    public int cutLossHours() {
        return holdScoring ? maxHoldHours : 0;
    }

    public void setMaxHoldHours(int hours) {
        this.maxHoldHours = Math.max(0, Math.min(336, hours));
    }

    public int getStartKeyCode() {
        return startKeyCode;
    }

    public void setStartKeyCode(int code) {
        this.startKeyCode = KeyUtil.sanitizeBind(code);
    }
}
