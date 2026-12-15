package com.killer560.hub.accadvisor;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Persisted "Accessory Advisor" settings - see {@link AccessoryAdvisor}. Ships disabled. Visual only. */
public final class AccessoryAdvisorConfig {

    /** How the next buys are ranked; the panel's label for each is {@link #label}. */
    public enum Mode {
        BEST_OVERALL("Best Overall"),
        UPGRADE_ONLY("Upgrade Only"),
        BUY_NEW("Buy New"),
        CHEAPEST("Cheapest"),
        CHEAPEST_PER_MP("Cheapest Per MP"),
        MOST_MP("Most MP");

        public final String label;

        Mode(String label) {
            this.label = label;
        }
    }

    /** What the buy plan works towards: at most {@link #coins}, or at least {@link #mp} more Magical Power. */
    public enum Goal {
        OFF("Goal: Off", 0, 0),
        COINS_10M("Budget: 10M", 10_000_000L, 0),
        COINS_25M("Budget: 25M", 25_000_000L, 0),
        COINS_50M("Budget: 50M", 50_000_000L, 0),
        COINS_100M("Budget: 100M", 100_000_000L, 0),
        COINS_250M("Budget: 250M", 250_000_000L, 0),
        COINS_500M("Budget: 500M", 500_000_000L, 0),
        COINS_1B("Budget: 1B", 1_000_000_000L, 0),
        COINS_5B("Budget: 5B", 5_000_000_000L, 0),
        MP_10("Goal: +10 MP", 0, 10),
        MP_25("Goal: +25 MP", 0, 25),
        MP_50("Goal: +50 MP", 0, 50),
        MP_100("Goal: +100 MP", 0, 100),
        MP_200("Goal: +200 MP", 0, 200);

        public final String label;
        public final long coins;
        public final int mp;

        Goal(String label, long coins, int mp) {
            this.label = label;
            this.coins = coins;
            this.mp = mp;
        }
    }

    public static final int MIN_ROWS = 3;
    public static final int MAX_ROWS = 15;

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-accadvisor.json");

    private static AccessoryAdvisorConfig instance;
    private static int version;

    private boolean enabled = false;
    private Mode mode = Mode.BEST_OVERALL;
    private int rows = 8;
    private boolean onlyMaxed = false;
    private boolean recombs = false;
    private boolean soulbound = false;
    private Goal goal = Goal.OFF;
    /** SkyBlock profile -> coins for one more bag slot, as Jacobus last showed it. */
    private final Map<String, Integer> slotCoins = new HashMap<>();

    private AccessoryAdvisorConfig() {
    }

    public static AccessoryAdvisorConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        AccessoryAdvisorConfig cfg = new AccessoryAdvisorConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.mode = ConfigJson.getEnum(obj, "mode", Mode.class, Mode.BEST_OVERALL);
            cfg.setRows(ConfigJson.getInt(obj, "rows", 8));
            cfg.onlyMaxed = ConfigJson.getBool(obj, "onlyMaxed", false);
            cfg.recombs = ConfigJson.getBool(obj, "recombs", false);
            cfg.soulbound = ConfigJson.getBool(obj, "soulbound", false);
            cfg.goal = ConfigJson.getEnum(obj, "goal", Goal.class, Goal.OFF);
            if (obj.get("slotCoins") instanceof JsonObject slots) {
                slots.keySet().forEach(k -> cfg.slotCoins.put(k, ConfigJson.getInt(slots, k, 0)));
            }
        }
        instance = cfg;
        version++;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("mode", mode.name());
        obj.addProperty("rows", rows);
        obj.addProperty("onlyMaxed", onlyMaxed);
        obj.addProperty("recombs", recombs);
        obj.addProperty("soulbound", soulbound);
        obj.addProperty("goal", goal.name());
        JsonObject slots = new JsonObject();
        slotCoins.forEach(slots::addProperty);
        obj.add("slotCoins", slots);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Moves on every change, so the panel rebuilds its rows only when a setting changed. */
    static int version() {
        return version;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        version++;
    }

    public Mode getMode() {
        return mode;
    }

    public void setMode(Mode mode) {
        this.mode = mode == null ? Mode.BEST_OVERALL : mode;
        version++;
    }

    public boolean isOnlyMaxed() {
        return onlyMaxed;
    }

    public void setOnlyMaxed(boolean onlyMaxed) {
        this.onlyMaxed = onlyMaxed;
        version++;
    }

    public boolean isRecombs() {
        return recombs;
    }

    public void setRecombs(boolean recombs) {
        this.recombs = recombs;
        version++;
    }

    public boolean isSoulbound() {
        return soulbound;
    }

    public void setSoulbound(boolean soulbound) {
        this.soulbound = soulbound;
        version++;
    }

    public Goal getGoal() {
        return goal;
    }

    public void setGoal(Goal goal) {
        this.goal = goal == null ? Goal.OFF : goal;
        version++;
    }

    /** Coins for one more bag slot on this SkyBlock profile, 0 until the player opened Jacobus' menu. */
    public int getSlotCoins(String profile) {
        return slotCoins.getOrDefault(profile, 0);
    }

    public void setSlotCoins(String profile, int coins) {
        slotCoins.put(profile, coins);
        version++;
    }

    public int getRows() {
        return rows;
    }

    public void setRows(int rows) {
        this.rows = Math.max(MIN_ROWS, Math.min(MAX_ROWS, rows));
        version++;
    }
}
