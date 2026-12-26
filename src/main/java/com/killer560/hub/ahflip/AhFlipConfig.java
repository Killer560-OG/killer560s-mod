package com.killer560.hub.ahflip;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/**
 * Settings of the AH Advisor (the scan and its chat lines), the AH Flipper (cheat build: the buying macro, and Auto
 * Relist) and the AH Price Buttons. The scan filters are shared by the Advisor and the Flipper.
 *
 * <p>Everything but the Price Buttons ships OFF. Every field is loaded, saved and has a getter and a setter.
 */
public final class AhFlipConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-ahflip.json");

    /** Slider ends of Min Profit %, Undercut (tenths of a percent) and Min Listings. */
    public static final int MAX_PROFIT_PERCENT = 100;
    public static final int MAX_UNDERCUT_TENTHS = 100;
    public static final int MAX_MIN_LISTINGS = 20;
    /** Coin stops of the Min Sell Price, Min Profit and Max Buy Price sliders (0 = off where it applies). */
    public static final long[] COIN_STEPS = {0L, 10_000L, 25_000L, 50_000L, 100_000L, 250_000L, 500_000L, 750_000L,
            1_000_000L, 2_500_000L, 5_000_000L, 7_500_000L, 10_000_000L, 25_000_000L, 50_000_000L, 100_000_000L,
            250_000_000L, 500_000_000L, 1_000_000_000L};
    /** Highest numbered Max Buys Per Session; 0 means no limit. */
    public static final int MAX_BUYS = 10;
    /** Highest numbered Max Unsold Per Item; 0 means no limit. */
    public static final int MAX_UNSOLD = 10;
    /** Relist Duration choices in hours (0 = whatever Hypixel's menu already shows; 336 = 14 days, Hypixel's longest). */
    public static final int[] RELIST_HOURS = {0, 1, 6, 12, 24, 48, 336};

    private static AhFlipConfig instance;

    // ---- AH Price Buttons (was the AH Price Copier) ----
    private boolean priceButtonsEnabled = false;
    /** Coins under the lowest BIN that Copy LBIN (and Auto Relist) take off (1 = the lowest BIN minus one coin, like
     *  the Copy Underbid Price). */
    private long copierUndercut = 1L;
    /** Auto Relist (cheat build) lists at the price you listed the same item at a moment ago over the lowest BIN. */
    private boolean copierOwnPrice = true;
    /** Auto copy per AhPriceButtons.Kind (LBIN, Average, Value exclusive; Last on top of any), all off by default. */
    private final boolean[] autoCopy = new boolean[AhPriceButtons.Kind.values().length];

    private boolean advisorEnabled = false;
    /** The buying macro. */
    private boolean flipperEnabled = false;
    private int minProfitPercent = 10;
    /** Tenths of a percent the relist undercuts the cheapest other BIN by (10 = 1.0%). */
    private int undercutTenths = 10;
    private long minSellPrice = 1_000_000L;
    private long minProfit = 250_000L;
    /** 0 = no cap beyond the purse. */
    private long maxBuyPrice = 0L;
    private int minListings = 3;
    private int macroMaxBuys = 3;
    private int maxUnsold = 0;
    private int startKeyCode = com.killer560.hub.util.KeyUtil.NONE;
    /** Cheat build: claim sold/expired/bought auctions and relist (AhRelistMacro). Off by default. */
    private boolean autoRelist = false;
    /** Hours Auto Relist lists for, one of RELIST_HOURS. */
    private int relistHours = 0;

    private AhFlipConfig() {
    }

    public static AhFlipConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        AhFlipConfig cfg = new AhFlipConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            cfg.priceButtonsEnabled = ConfigJson.getBool(o, "priceButtonsEnabled", cfg.priceButtonsEnabled);
            cfg.copierUndercut = Math.max(0, Math.min(1_000_000L, ConfigJson.getLong(o, "copierUndercut", cfg.copierUndercut)));
            cfg.copierOwnPrice = ConfigJson.getBool(o, "copierOwnPrice", cfg.copierOwnPrice);
            for (AhPriceButtons.Kind k : AhPriceButtons.Kind.values()) { // setAutoCopy keeps the last of the first three
                cfg.setAutoCopy(k, ConfigJson.getBool(o, "autoCopy-" + k.id, false));
            }
            cfg.flipperEnabled = ConfigJson.getBool(o, "flipperEnabled", cfg.flipperEnabled);
            cfg.advisorEnabled = ConfigJson.getBool(o, "advisorEnabled", cfg.advisorEnabled);
            cfg.minProfitPercent = clamp(ConfigJson.getInt(o, "minProfitPercent", cfg.minProfitPercent), 1, 1000);
            cfg.undercutTenths = clamp(ConfigJson.getInt(o, "undercutTenths", cfg.undercutTenths), 0, 500);
            cfg.minSellPrice = clampCoins(ConfigJson.getLong(o, "minSellPrice", cfg.minSellPrice));
            cfg.minProfit = clampCoins(ConfigJson.getLong(o, "minProfit", cfg.minProfit));
            cfg.maxBuyPrice = clampCoins(ConfigJson.getLong(o, "maxBuyPrice", cfg.maxBuyPrice));
            cfg.minListings = clamp(ConfigJson.getInt(o, "minListings", cfg.minListings), 1, 1000);
            cfg.macroMaxBuys = clamp(ConfigJson.getInt(o, "macroMaxBuys", cfg.macroMaxBuys), 0, MAX_BUYS);
            cfg.maxUnsold = clamp(ConfigJson.getInt(o, "maxUnsold", cfg.maxUnsold), 0, MAX_UNSOLD);
            cfg.autoRelist = ConfigJson.getBool(o, "autoRelist", cfg.autoRelist);
            cfg.setStartKeyCode(ConfigJson.getInt(o, "startKeyCode", cfg.startKeyCode));
            cfg.setRelistHours(ConfigJson.getInt(o, "relistHours", cfg.relistHours));
        }
        instance = cfg;
        if (o != null && !o.has("advisorEnabled")) {
            cfg.migrate(o);
        }
    }

    /** The one-card file: the flipper's switch ran the scan, its Run Mode said whether it bought, and Auto Relist sat
     *  under it. Nothing that buys or lists comes on that was not already running. */
    private void migrate(JsonObject o) {
        boolean macro = "MAIN".equals(ConfigJson.getString(o, "runMode", ""));
        advisorEnabled = flipperEnabled;
        autoRelist &= flipperEnabled;
        flipperEnabled &= macro;
        if (!macro || !com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            // A toggle key that only ran the chat scan must not start buying.
            com.killer560.hub.gui.ModuleKeybinds.move("AhFlipperTab", "AhAdvisorTab");
        }
        save();
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("priceButtonsEnabled", priceButtonsEnabled);
        o.addProperty("copierUndercut", copierUndercut);
        o.addProperty("copierOwnPrice", copierOwnPrice);
        for (AhPriceButtons.Kind k : AhPriceButtons.Kind.values()) {
            o.addProperty("autoCopy-" + k.id, autoCopy[k.ordinal()]);
        }
        o.addProperty("advisorEnabled", advisorEnabled);
        o.addProperty("flipperEnabled", flipperEnabled);
        o.addProperty("minProfitPercent", minProfitPercent);
        o.addProperty("undercutTenths", undercutTenths);
        o.addProperty("minSellPrice", minSellPrice);
        o.addProperty("minProfit", minProfit);
        o.addProperty("maxBuyPrice", maxBuyPrice);
        o.addProperty("minListings", minListings);
        o.addProperty("macroMaxBuys", macroMaxBuys);
        o.addProperty("maxUnsold", maxUnsold);
        o.addProperty("autoRelist", autoRelist);
        o.addProperty("startKeyCode", startKeyCode);
        o.addProperty("relistHours", relistHours);
        ConfigJson.write(CONFIG_PATH, o);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static long clampCoins(long v) {
        return Math.max(0L, Math.min(100_000_000_000L, v));
    }

    /** Index of the stop at or under {@code value} (0 when it is under them all): where a slider's knob sits. */
    public static int stopIndex(long[] stops, long value) {
        int at = 0;
        for (int i = 0; i < stops.length; i++) {
            if (stops[i] <= value) {
                at = i;
            }
        }
        return at;
    }

    /** Gated on "Skyblock Only" like every feature's master getter. */
    public boolean isPriceButtonsEnabled() {
        return priceButtonsEnabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isPriceButtonsEnabledRaw() {
        return priceButtonsEnabled;
    }

    public void setPriceButtonsEnabled(boolean on) {
        this.priceButtonsEnabled = on;
    }

    public boolean isAutoCopy(AhPriceButtons.Kind k) {
        return autoCopy[k.ordinal()];
    }

    /** Turning LBIN, Average or Value on turns the other two off; My Last Price is independent. */
    public void setAutoCopy(AhPriceButtons.Kind k, boolean on) {
        if (on && k != AhPriceButtons.Kind.LAST) {
            for (AhPriceButtons.Kind o : AhPriceButtons.Kind.values()) {
                if (o != AhPriceButtons.Kind.LAST) {
                    autoCopy[o.ordinal()] = false;
                }
            }
        }
        autoCopy[k.ordinal()] = on;
    }

    public long getCopierUndercut() {
        return copierUndercut;
    }

    public void setCopierUndercut(long coins) {
        this.copierUndercut = Math.max(0, Math.min(1_000_000L, coins));
    }

    /** Stops of the AH Price Buttons' Undercut slider, in coins. */
    public static final long[] COPIER_UNDERCUT_STEPS = {0L, 1L, 10L, 100L, 1_000L, 10_000L, 100_000L, 1_000_000L};

    public boolean isCopierOwnPrice() {
        return copierOwnPrice;
    }

    public void setCopierOwnPrice(boolean on) {
        this.copierOwnPrice = on;
    }

    public boolean isAdvisorEnabled() {
        return advisorEnabled && com.killer560.hub.fliphub.FlipHubConfig.on() && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isAdvisorEnabledRaw() {
        return advisorEnabled;
    }

    public void setAdvisorEnabled(boolean on) {
        this.advisorEnabled = on;
    }

    /** The macro may buy: cheat build and the AH Flipper on. */
    public boolean isFlipperEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && flipperEnabled && com.killer560.hub.fliphub.FlipHubConfig.on()
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isFlipperEnabledRaw() {
        return flipperEnabled;
    }

    public void setFlipperEnabled(boolean on) {
        this.flipperEnabled = on;
    }

    public int getMinProfitPercent() {
        return minProfitPercent;
    }

    public void setMinProfitPercent(int p) {
        this.minProfitPercent = clamp(p, 1, 1000);
    }

    public int getUndercutTenths() {
        return undercutTenths;
    }

    public void setUndercutTenths(int tenths) {
        this.undercutTenths = clamp(tenths, 0, 500);
    }

    public long getMinSellPrice() {
        return minSellPrice;
    }

    public void setMinSellPrice(long coins) {
        this.minSellPrice = clampCoins(coins);
    }

    public long getMinProfit() {
        return minProfit;
    }

    public void setMinProfit(long coins) {
        this.minProfit = clampCoins(coins);
    }

    public long getMaxBuyPrice() {
        return maxBuyPrice;
    }

    public void setMaxBuyPrice(long coins) {
        this.maxBuyPrice = clampCoins(coins);
    }

    public int getMinListings() {
        return minListings;
    }

    public void setMinListings(int n) {
        this.minListings = clamp(n, 1, 1000);
    }

    public int getStartKeyCode() {
        return startKeyCode;
    }

    public void setStartKeyCode(int code) {
        this.startKeyCode = com.killer560.hub.util.KeyUtil.sanitizeBind(code);
    }

    public int getMacroMaxBuys() {
        return macroMaxBuys;
    }

    public void setMacroMaxBuys(int n) {
        this.macroMaxBuys = clamp(n, 0, MAX_BUYS);
    }

    public int getMaxUnsold() {
        return maxUnsold;
    }

    public void setMaxUnsold(int n) {
        this.maxUnsold = clamp(n, 0, MAX_UNSOLD);
    }

    public boolean isAutoRelist() {
        return autoRelist;
    }

    public void setAutoRelist(boolean on) {
        this.autoRelist = on;
    }

    public int getRelistHours() {
        return relistHours;
    }

    /** Anything that is not one of RELIST_HOURS reads as 0 (unchanged). */
    public void setRelistHours(int hours) {
        this.relistHours = java.util.Arrays.stream(RELIST_HOURS).anyMatch(h -> h == hours) ? hours : 0;
    }

    /** Auto Relist may act: cheat build and its own switch. */
    public boolean isRelistActive() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoRelist && com.killer560.hub.fliphub.FlipHubConfig.on()
                && com.killer560.hub.util.SkyblockGate.allows();
    }
}
