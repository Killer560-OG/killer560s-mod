package com.killer560.hub.croesus;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Settings for Chest Profit, the Croesus Profit Logger and Auto Croesus; everything ships OFF. */
public final class CroesusConfig {

    /** What decides whether Auto Croesus spends a real Dungeon Chest Key on a second chest: a set profit ({@link #autoKeyMinProfitK}) or the key's live Bazaar price, falling back to the set profit while prices have not loaded. */
    public enum ChestKeyMode {
        SET_PROFIT("Set Profit"), KEY_INSTA_BUY("Key Insta-Buy"), KEY_BUY_OFFER("Key Buy-Offer");

        public final String label;

        ChestKeyMode(String label) {
            this.label = label;
        }

        public ChestKeyMode next() {
            return values()[(ordinal() + 1) % values().length];
        }

        public ChestKeyMode previous() {
            return values()[(values().length + ordinal() - 1) % values().length];
        }
    }

    /**
     * What a Bazaar item in a dungeon chest is worth. Hypixel's quick_status names them backward (docs/LESSONS.md):
     * {@code sellPrice} is an instant sell, {@code buyPrice} the cheapest sell offer. Auction items stay on lowest BIN.
     */
    public enum PriceMode {
        INSTA_SELL("Insta-Sell"), SELL_OFFER("Sell Offer");

        public final String label;

        PriceMode(String label) {
            this.label = label;
        }

        public boolean sellOffer() {
            return this == SELL_OFFER;
        }
    }

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-croesus.json");

    public static final int MIN_DELAY_BOUND_MS = 100;
    public static final int MAX_DELAY_BOUND_MS = 2000;
    /** Min-profit slider range for Auto Croesus, in thousands of coins (0 - 20M). */
    public static final int MAX_MIN_PROFIT_K = 20_000;
    /** Chest Key Min Profit runs 0 to 2,000,000 in 20k steps. */
    public static final int MAX_KEY_MIN_PROFIT_K = 2_000;
    public static final int KEY_MIN_PROFIT_STEP_K = 20;

    private static CroesusConfig instance;

    private boolean chestProfitEnabled = false;
    private boolean includeEssence = true;
    /** In a run's chest view: the most profitable chest at its normal cost, green (the free claim). Was "Highlight Best", carried over on load. */
    private boolean highlightFreeChest = true;
    /** In a run's chest view: the one chest worth coming back for with a Dungeon Chest Key, orange (the same rule as "needs a key" in the run list). Not carried over from the old "Second Best With Key". */
    private boolean highlightKeyChest = true;
    public static final int DEFAULT_CHEST_FREE_COLOR = 0x3FD94A;
    public static final int DEFAULT_CHEST_KEY_COLOR = 0xFF9A1F;
    private int chestFreeColor = DEFAULT_CHEST_FREE_COLOR;
    private int chestKeyColor = DEFAULT_CHEST_KEY_COLOR;
    /** Color the run heads in the Croesus menu by whether anything has been claimed from them yet. */
    private boolean highlightRuns = false;
    /** Highlight Runs' colors: a light tint and thin inset border on a run nothing was claimed from, a dark tint on a claimed one. RGB; alphas are fixed in ChestProfitFeature. */
    public static final int DEFAULT_RUN_UNCLAIMED_COLOR = 0xFF8C1A;
    public static final int DEFAULT_RUN_CLAIMED_COLOR = 0x202020;
    /** A claimed run whose second chest is worth a key (Auto Croesus's key rules); never hidden. Solid purple-magenta fill with a thick border and key mark so it reads apart from the other states. */
    public static final int DEFAULT_RUN_KEY_COLOR = 0x9B00B2;
    /** Earlier needs-a-key defaults (gold, 0xCC0096): a config still on one moves to the new one. */
    static final int[] LEGACY_RUN_KEY_COLORS = {0xFFD000, 0xCC0096};
    /** A claimed run whose chests were not looked at yet: a solid 2 px muted teal outline, no fill, no mark. */
    public static final int DEFAULT_RUN_UNKNOWN_COLOR = 0x728F8D;
    /** Earlier not-looked-at default (bright cyan): a config still on it moves to the muted one. */
    static final int[] LEGACY_RUN_UNKNOWN_COLORS = {0x7DF9FF};
    private int runUnknownColor = DEFAULT_RUN_UNKNOWN_COLOR;
    /** A one-line key to the run colors in the Croesus info box. */
    private boolean showRunLegend = true;
    /** Claimed, no key used, nothing left worth a key: a muted gray-blue 2 px outline, apart from the key-used tint and the needs-a-key magenta (also for a protanope). */
    public static final int DEFAULT_RUN_OPENED_COLOR = 0x798FAD;
    /** Earlier opened defaults (0x3A4A66, 0x2F6FD0, 0x578DD9): a config still on one moves to the new one. */
    static final int[] LEGACY_RUN_OPENED_COLORS = {0x3A4A66, 0x2F6FD0, 0x578DD9};
    private int runKeyColor = DEFAULT_RUN_KEY_COLOR;
    private int runOpenedColor = DEFAULT_RUN_OPENED_COLOR;
    private int runUnclaimedColor = DEFAULT_RUN_UNCLAIMED_COLOR;
    private int runClaimedColor = DEFAULT_RUN_CLAIMED_COLOR;
    /** Runs already claimed from draw as empty slots, show no tooltip and take no click (Auto Croesus still reads and clicks the real slots). */
    private boolean hideOpenedRuns = false;
    /** See {@link PriceMode}. A config without the key starts where the RNG Meter's "Use Instant-Buy Price" left it (on = buyPrice = Sell Offer). */
    private PriceMode priceMode = PriceMode.INSTA_SELL;
    private boolean loggerEnabled = false;
    private boolean loggerChatSummary = true;
    private boolean autoCroesusEnabled = false;
    private int autoMinProfitK = 0;
    private int autoMinDelayMs = 350;
    private int autoMaxDelayMs = 700;
    /** Spend a Dungeon Chest Key on a further chest in the same run when it clears {@link #autoKeyMinProfitK}. */
    private boolean autoUseChestKeys = false;
    private int autoKeyMinProfitK = 1_000;
    /** Key Buy-Offer by default. */
    private ChestKeyMode chestKeyMode = ChestKeyMode.KEY_BUY_OFFER;
    /** One-time: a file saved before the default changed carries the old default (Set Profit), which is moved to Key Buy-Offer once; a later pick stays. */
    private boolean chestKeyModeDefaulted = true;
    /** Spend a Kismet Feather on a Bedrock chest whose profit is below {@link #autoRerollBelowK}. */
    private boolean autoUseKismets = false;
    private int autoRerollBelowK = 1_000;
    /** The floors Auto Croesus may spend a Kismet on, every floor by default: "F1".."F7", "M1".."M7". */
    private final java.util.Set<String> rerollFloors = new java.util.LinkedHashSet<>(java.util.List.of("F7", "M7"));
    public static final java.util.List<String> ALL_FLOORS = java.util.List.of(
            "F1", "F2", "F3", "F4", "F5", "F6", "F7", "M1", "M2", "M3", "M4", "M5", "M6", "M7");
    /** Reroll Protection ("Reroll Value"): his click on a chest's Kismet "Reroll Chest" button is dropped while the chest's profit is above {@link #rerollProtectAboveK}. Ctrl lets it through. */
    private boolean rerollProtection = false;
    /** The default, 5M. */
    private int rerollProtectAboveK = 5_000;
    /** The Kismet Feathers he carries, drawn as the reroll button's stack number. */
    private boolean kismetCount = false;
    /** Reroll Advice: the reroll button reads whether a fresh chest is worth more, on average, than this one (advice only). */
    private boolean rerollAdvice = false;
    /** Auto Croesus rerolls by that same advice instead of the fixed Reroll Below (falls back to it with too few claims). */
    private boolean autoRerollByValue = false;
    /** Croesus Chests HUD: Hypixel's tab line " Unclaimed chests: N" as "N/60", and his Kismet Feathers, outside the menu. */
    private boolean chestCountHud = false;
    /** A chat warning once the unclaimed count reaches this ("Chest Warning Threshold", 55). */
    private int chestWarnAt = 55;
    public static final int MAX_CHEST_WARN_AT = 60;

    private CroesusConfig() {
    }

    public static CroesusConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new CroesusConfig();
            instance.priceMode = legacyPriceMode();
            return;
        }
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            CroesusConfig cfg = new CroesusConfig();
            cfg.chestProfitEnabled = ConfigJson.getBool(obj, "chestProfitEnabled", cfg.chestProfitEnabled);
            cfg.includeEssence = ConfigJson.getBool(obj, "includeEssence", cfg.includeEssence);
            cfg.highlightFreeChest = ConfigJson.getBool(obj, "highlightFreeChest",
                    ConfigJson.getBool(obj, "highlightBest", cfg.highlightFreeChest));
            cfg.highlightKeyChest = ConfigJson.getBool(obj, "highlightKeyChest", cfg.highlightKeyChest);
            cfg.chestFreeColor = ConfigJson.getInt(obj, "chestFreeColor", cfg.chestFreeColor) & 0xFFFFFF;
            cfg.chestKeyColor = ConfigJson.getInt(obj, "chestKeyColor", cfg.chestKeyColor) & 0xFFFFFF;
            cfg.highlightRuns = ConfigJson.getBool(obj, "highlightRuns", cfg.highlightRuns);
            cfg.runUnclaimedColor = ConfigJson.getInt(obj, "runUnclaimedColor", cfg.runUnclaimedColor) & 0xFFFFFF;
            cfg.runClaimedColor = ConfigJson.getInt(obj, "runClaimedColor", cfg.runClaimedColor) & 0xFFFFFF;
            cfg.runKeyColor = ConfigJson.getInt(obj, "runKeyColor", cfg.runKeyColor) & 0xFFFFFF;
            if (java.util.Arrays.stream(LEGACY_RUN_KEY_COLORS).anyMatch(c -> c == cfg.runKeyColor)) {
                cfg.runKeyColor = DEFAULT_RUN_KEY_COLOR; // still on the old default: the new palette; a picked color stays
            }
            cfg.runUnknownColor = ConfigJson.getInt(obj, "runUnknownColor", cfg.runUnknownColor) & 0xFFFFFF;
            for (int legacy : LEGACY_RUN_UNKNOWN_COLORS) {
                if (cfg.runUnknownColor == legacy) {
                    cfg.runUnknownColor = DEFAULT_RUN_UNKNOWN_COLOR;
                }
            }
            cfg.showRunLegend = ConfigJson.getBool(obj, "showRunLegend", cfg.showRunLegend);
            cfg.runOpenedColor = ConfigJson.getInt(obj, "runOpenedColor", cfg.runOpenedColor) & 0xFFFFFF;
            for (int legacy : LEGACY_RUN_OPENED_COLORS) {
                if (cfg.runOpenedColor == legacy) {
                    cfg.runOpenedColor = DEFAULT_RUN_OPENED_COLOR;
                }
            }
            cfg.hideOpenedRuns = ConfigJson.getBool(obj, "hideOpenedRuns", cfg.hideOpenedRuns);
            cfg.priceMode = obj.has("priceMode")
                    ? ConfigJson.getEnum(obj, "priceMode", PriceMode.class, PriceMode.INSTA_SELL) : legacyPriceMode();
            cfg.loggerEnabled = ConfigJson.getBool(obj, "loggerEnabled", cfg.loggerEnabled);
            cfg.loggerChatSummary = ConfigJson.getBool(obj, "loggerChatSummary", cfg.loggerChatSummary);
            cfg.autoCroesusEnabled = ConfigJson.getBool(obj, "autoCroesusEnabled", cfg.autoCroesusEnabled);
            cfg.autoMinProfitK = clamp(ConfigJson.getInt(obj, "autoMinProfitK", cfg.autoMinProfitK), 0, MAX_MIN_PROFIT_K);
            cfg.autoMinDelayMs = clamp(ConfigJson.getInt(obj, "autoMinDelayMs", cfg.autoMinDelayMs), MIN_DELAY_BOUND_MS, MAX_DELAY_BOUND_MS);
            cfg.autoMaxDelayMs = clamp(ConfigJson.getInt(obj, "autoMaxDelayMs", cfg.autoMaxDelayMs), MIN_DELAY_BOUND_MS, MAX_DELAY_BOUND_MS);
            cfg.autoUseChestKeys = ConfigJson.getBool(obj, "autoUseChestKeys", cfg.autoUseChestKeys);
            cfg.autoKeyMinProfitK = keyStep(ConfigJson.getInt(obj, "autoKeyMinProfitK", cfg.autoKeyMinProfitK));
            cfg.chestKeyMode = ConfigJson.getEnum(obj, "chestKeyMode", ChestKeyMode.class, cfg.chestKeyMode);
            // decided from the OLD file's keys: no marker = written before the default moved
            if (!obj.has("chestKeyModeDefaulted") && cfg.chestKeyMode == ChestKeyMode.SET_PROFIT) {
                cfg.chestKeyMode = ChestKeyMode.KEY_BUY_OFFER;
            }
            cfg.autoUseKismets = ConfigJson.getBool(obj, "autoUseKismets", cfg.autoUseKismets);
            cfg.autoRerollBelowK = clamp(ConfigJson.getInt(obj, "autoRerollBelowK", cfg.autoRerollBelowK), 0, MAX_MIN_PROFIT_K);
            if (obj.has("rerollFloors")) {
                cfg.rerollFloors.clear();
                for (String f : ConfigJson.getString(obj, "rerollFloors", "").split(",")) {
                    if (ALL_FLOORS.contains(f.trim())) {
                        cfg.rerollFloors.add(f.trim());
                    }
                }
            }
            cfg.rerollProtection = ConfigJson.getBool(obj, "rerollProtection", cfg.rerollProtection);
            cfg.rerollProtectAboveK = clamp(ConfigJson.getInt(obj, "rerollProtectAboveK", cfg.rerollProtectAboveK), 0, MAX_MIN_PROFIT_K);
            cfg.kismetCount = ConfigJson.getBool(obj, "kismetCount", cfg.kismetCount);
            cfg.rerollAdvice = ConfigJson.getBool(obj, "rerollAdvice", cfg.rerollAdvice);
            cfg.autoRerollByValue = ConfigJson.getBool(obj, "autoRerollByValue", cfg.autoRerollByValue);
            cfg.chestCountHud = ConfigJson.getBool(obj, "chestCountHud", cfg.chestCountHud);
            cfg.chestWarnAt = clamp(ConfigJson.getInt(obj, "chestWarnAt", cfg.chestWarnAt), 1, MAX_CHEST_WARN_AT);
            // Same min <= max invariant the setters enforce (a hand-edit could otherwise load min > max).
            if (cfg.autoMaxDelayMs < cfg.autoMinDelayMs) {
                cfg.autoMaxDelayMs = cfg.autoMinDelayMs;
            }
            instance = cfg;
        } catch (Exception e) {
            instance = new CroesusConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("chestProfitEnabled", chestProfitEnabled);
        obj.addProperty("includeEssence", includeEssence);
        obj.addProperty("highlightFreeChest", highlightFreeChest);
        obj.addProperty("highlightKeyChest", highlightKeyChest);
        obj.addProperty("chestFreeColor", chestFreeColor);
        obj.addProperty("chestKeyColor", chestKeyColor);
        obj.addProperty("highlightRuns", highlightRuns);
        obj.addProperty("runUnclaimedColor", runUnclaimedColor);
        obj.addProperty("runClaimedColor", runClaimedColor);
        obj.addProperty("runKeyColor", runKeyColor);
        obj.addProperty("runUnknownColor", runUnknownColor);
        obj.addProperty("showRunLegend", showRunLegend);
        obj.addProperty("runOpenedColor", runOpenedColor);
        obj.addProperty("hideOpenedRuns", hideOpenedRuns);
        obj.addProperty("priceMode", priceMode.name());
        obj.addProperty("loggerEnabled", loggerEnabled);
        obj.addProperty("loggerChatSummary", loggerChatSummary);
        obj.addProperty("autoCroesusEnabled", autoCroesusEnabled);
        obj.addProperty("autoMinProfitK", autoMinProfitK);
        obj.addProperty("autoMinDelayMs", autoMinDelayMs);
        obj.addProperty("autoMaxDelayMs", autoMaxDelayMs);
        obj.addProperty("autoUseChestKeys", autoUseChestKeys);
        obj.addProperty("autoKeyMinProfitK", autoKeyMinProfitK);
        obj.addProperty("chestKeyMode", chestKeyMode.name());
        obj.addProperty("chestKeyModeDefaulted", chestKeyModeDefaulted);
        obj.addProperty("autoUseKismets", autoUseKismets);
        obj.addProperty("autoRerollBelowK", autoRerollBelowK);
        obj.addProperty("rerollFloors", String.join(",", rerollFloors));
        obj.addProperty("rerollProtection", rerollProtection);
        obj.addProperty("rerollProtectAboveK", rerollProtectAboveK);
        obj.addProperty("kismetCount", kismetCount);
        obj.addProperty("rerollAdvice", rerollAdvice);
        obj.addProperty("autoRerollByValue", autoRerollByValue);
        obj.addProperty("chestCountHud", chestCountHud);
        obj.addProperty("chestWarnAt", chestWarnAt);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** A Chest Key Min Profit in k, clamped to 0..{@link #MAX_KEY_MIN_PROFIT_K} and snapped to the 20k step. */
    public static int keyStep(int k) {
        int c = clamp(k, 0, MAX_KEY_MIN_PROFIT_K);
        return Math.min(MAX_KEY_MIN_PROFIT_K, Math.round(c / (float) KEY_MIN_PROFIT_STEP_K) * KEY_MIN_PROFIT_STEP_K);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public boolean isChestProfitEnabled() {
        return chestProfitEnabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setChestProfitEnabled(boolean v) {
        this.chestProfitEnabled = v;
    }

    private static PriceMode legacyPriceMode() {
        try {
            return com.killer560.hub.rngmeter.RngMeterConfig.getInstance().isUseInstantBuyPrice()
                    ? PriceMode.SELL_OFFER : PriceMode.INSTA_SELL;
        } catch (Exception e) {
            return PriceMode.INSTA_SELL;
        }
    }

    public PriceMode getPriceMode() {
        return priceMode;
    }

    public void setPriceMode(PriceMode mode) {
        priceMode = mode == null ? PriceMode.INSTA_SELL : mode;
    }

    public boolean isIncludeEssence() {
        return includeEssence;
    }

    public void setIncludeEssence(boolean v) {
        this.includeEssence = v;
    }

    public boolean isHighlightFreeChest() {
        return highlightFreeChest;
    }

    public void setHighlightFreeChest(boolean v) {
        this.highlightFreeChest = v;
    }

    public boolean isHighlightKeyChest() {
        return highlightKeyChest;
    }

    public void setHighlightKeyChest(boolean v) {
        this.highlightKeyChest = v;
    }

    public int getChestFreeColor() {
        return chestFreeColor;
    }

    public void setChestFreeColor(int rgb) {
        this.chestFreeColor = rgb & 0xFFFFFF;
    }

    public int getChestKeyColor() {
        return chestKeyColor;
    }

    /** As drawn: the untouched default follows the menu theme, a picked color stays. */
    public int drawnChestKeyColor() {
        return com.killer560.hub.gui.ThemeAccent.orDefault(chestKeyColor, DEFAULT_CHEST_KEY_COLOR);
    }

    public void setChestKeyColor(int rgb) {
        this.chestKeyColor = rgb & 0xFFFFFF;
    }

    public boolean isHighlightRuns() {
        return highlightRuns;
    }

    public void setHighlightRuns(boolean v) {
        this.highlightRuns = v;
    }

    public int getRunUnclaimedColor() {
        return runUnclaimedColor;
    }

    /** As drawn: the untouched default follows the menu theme, a picked color stays. */
    public int drawnRunUnclaimedColor() {
        return com.killer560.hub.gui.ThemeAccent.orDefault(runUnclaimedColor, DEFAULT_RUN_UNCLAIMED_COLOR);
    }

    public void setRunUnclaimedColor(int rgb) {
        this.runUnclaimedColor = rgb & 0xFFFFFF;
    }

    public int getRunClaimedColor() {
        return runClaimedColor;
    }

    public void setRunClaimedColor(int rgb) {
        this.runClaimedColor = rgb & 0xFFFFFF;
    }

    public int getRunKeyColor() {
        return runKeyColor;
    }

    public void setRunKeyColor(int rgb) {
        this.runKeyColor = rgb & 0xFFFFFF;
    }

    public int getRunUnknownColor() {
        return runUnknownColor;
    }

    public void setRunUnknownColor(int rgb) {
        this.runUnknownColor = rgb & 0xFFFFFF;
    }

    public boolean isShowRunLegend() {
        return showRunLegend;
    }

    public void setShowRunLegend(boolean v) {
        this.showRunLegend = v;
    }

    public int getRunOpenedColor() {
        return runOpenedColor;
    }

    public void setRunOpenedColor(int rgb) {
        this.runOpenedColor = rgb & 0xFFFFFF;
    }

    public boolean isHideOpenedRuns() {
        return hideOpenedRuns;
    }

    public void setHideOpenedRuns(boolean v) {
        this.hideOpenedRuns = v;
    }


    public boolean isLoggerEnabled() {
        return loggerEnabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setLoggerEnabled(boolean v) {
        this.loggerEnabled = v;
    }

    public boolean isLoggerChatSummary() {
        return loggerChatSummary;
    }

    public void setLoggerChatSummary(boolean v) {
        this.loggerChatSummary = v;
    }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED}: real automated clicking. */
    public boolean isAutoCroesusEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoCroesusEnabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean getAutoCroesusEnabledRaw() {
        return autoCroesusEnabled;
    }

    public void setAutoCroesusEnabled(boolean v) {
        this.autoCroesusEnabled = v;
    }

    public int getAutoMinProfitK() {
        return autoMinProfitK;
    }

    public void setAutoMinProfitK(int v) {
        this.autoMinProfitK = clamp(v, 0, MAX_MIN_PROFIT_K);
    }

    public int getAutoMinDelayMs() {
        return autoMinDelayMs;
    }

    public void setAutoMinDelayMs(int v) {
        this.autoMinDelayMs = clamp(v, MIN_DELAY_BOUND_MS, MAX_DELAY_BOUND_MS);
        if (autoMaxDelayMs < autoMinDelayMs) {
            autoMaxDelayMs = autoMinDelayMs;
        }
    }

    public int getAutoMaxDelayMs() {
        return autoMaxDelayMs;
    }

    public void setAutoMaxDelayMs(int v) {
        this.autoMaxDelayMs = clamp(v, MIN_DELAY_BOUND_MS, MAX_DELAY_BOUND_MS);
        if (autoMinDelayMs > autoMaxDelayMs) {
            autoMinDelayMs = autoMaxDelayMs;
        }
    }

    public boolean isAutoUseChestKeys() {
        return autoUseChestKeys;
    }

    public void setAutoUseChestKeys(boolean v) {
        this.autoUseChestKeys = v;
    }

    public int getAutoKeyMinProfitK() {
        return autoKeyMinProfitK;
    }

    public void setAutoKeyMinProfitK(int v) {
        this.autoKeyMinProfitK = keyStep(v);
    }

    public ChestKeyMode getChestKeyMode() {
        return chestKeyMode;
    }

    public void setChestKeyMode(ChestKeyMode v) {
        this.chestKeyMode = v == null ? ChestKeyMode.SET_PROFIT : v;
    }

    public boolean isAutoUseKismets() {
        return autoUseKismets;
    }

    public void setAutoUseKismets(boolean v) {
        this.autoUseKismets = v;
    }

    public int getAutoRerollBelowK() {
        return autoRerollBelowK;
    }

    public void setAutoRerollBelowK(int v) {
        this.autoRerollBelowK = clamp(v, 0, MAX_MIN_PROFIT_K);
    }

    public boolean isRerollFloor(String floor) {
        return floor != null && rerollFloors.contains(floor);
    }

    public void setRerollFloor(String floor, boolean on) {
        if (!ALL_FLOORS.contains(floor)) {
            return;
        }
        if (on) {
            rerollFloors.add(floor);
        } else {
            rerollFloors.remove(floor);
        }
    }

    /** Every floor is selected - then a run whose floor could not be read may still be rerolled. */
    public boolean isRerollEveryFloor() {
        return rerollFloors.containsAll(ALL_FLOORS);
    }

    public boolean isRerollProtection() {
        return rerollProtection && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isRerollProtectionRaw() {
        return rerollProtection;
    }

    public void setRerollProtection(boolean v) {
        this.rerollProtection = v;
    }

    public int getRerollProtectAboveK() {
        return rerollProtectAboveK;
    }

    public void setRerollProtectAboveK(int v) {
        this.rerollProtectAboveK = clamp(v, 0, MAX_MIN_PROFIT_K);
    }

    public boolean isKismetCount() {
        return kismetCount && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isKismetCountRaw() {
        return kismetCount;
    }

    public void setKismetCount(boolean v) {
        this.kismetCount = v;
    }

    public boolean isRerollAdvice() {
        return rerollAdvice && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isRerollAdviceRaw() {
        return rerollAdvice;
    }

    public void setRerollAdvice(boolean v) {
        this.rerollAdvice = v;
    }

    public boolean isAutoRerollByValue() {
        return autoRerollByValue;
    }

    public void setAutoRerollByValue(boolean v) {
        this.autoRerollByValue = v;
    }

    public boolean isChestCountHud() {
        return chestCountHud && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isChestCountHudRaw() {
        return chestCountHud;
    }

    public void setChestCountHud(boolean v) {
        this.chestCountHud = v;
    }

    public int getChestWarnAt() {
        return chestWarnAt;
    }

    public void setChestWarnAt(int v) {
        this.chestWarnAt = clamp(v, 1, MAX_CHEST_WARN_AT);
    }
}
