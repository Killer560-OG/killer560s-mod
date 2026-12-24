package com.killer560.hub.lowball;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.pricetooltip.PriceTooltipFeature;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/** Settings of the Lowball Calculator, the Trade Log, Lowball Ads and Seller Highlight. All ship disabled. */
public final class LowballConfig {

    public static final int MIN_PERCENT = 10, MAX_PERCENT = 100;
    public static final int MAX_AD_LINES = 8, MAX_AD_LENGTH = 200, MAX_WORDS_LENGTH = 300;
    public static final String DEFAULT_SELLER_WORDS = "selling, quickselling, quick sell, lf lowball, lowball me, taking lowballs";

    /** What an item's market value is taken from. */
    public enum Basis {
        ITEM_VALUE("Item Value"), REAL_SALES("Real Sales"), LOWEST_BIN("Lowest BIN"), SAFE("Lower of BIN and Average");

        public final String label;

        Basis(String label) {
            this.label = label;
        }
    }

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-lowball.json");

    private static final BoolFields<LowballConfig> SWITCHES = new BoolFields<LowballConfig>()
            .add("calculator", false, c -> c.calculator, (c, v) -> c.calculator = v)
            .add("tooltipLine", false, c -> c.tooltipLine, (c, v) -> c.tooltipLine = v)
            .add("tradeLog", false, c -> c.tradeLog, (c, v) -> c.tradeLog = v)
            .add("tradeSummary", true, c -> c.tradeSummary, (c, v) -> c.tradeSummary = v)
            .add("ads", false, c -> c.ads, (c, v) -> c.ads = v)
            .add("autoSend", true, c -> c.autoSend, (c, v) -> c.autoSend = v)
            .add("sellerHighlight", false, c -> c.sellerHighlight, (c, v) -> c.sellerHighlight = v);

    private static LowballConfig instance;

    private boolean calculator = false;
    private boolean tooltipLine = false;
    private boolean tradeLog = false;
    private boolean tradeSummary = true;
    private int lowPercent = 70;
    private int highPercent = 85;
    private Basis basis = Basis.REAL_SALES;
    private boolean ads = false;
    private boolean autoSend = true;
    private int adKey = KeyUtil.NONE;
    /** Copied on write: {@link #save} may read it off the game thread. */
    private final List<String> adLines = new CopyOnWriteArrayList<>();
    private int adTurn = 0;
    private boolean sellerHighlight = false;
    private String sellerWords = DEFAULT_SELLER_WORDS;

    private LowballConfig() {
    }

    public static LowballConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        LowballConfig cfg = new LowballConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            SWITCHES.load(cfg, obj);
            cfg.lowPercent = clamp(ConfigJson.getInt(obj, "lowPercent", 70));
            cfg.highPercent = Math.max(cfg.lowPercent, clamp(ConfigJson.getInt(obj, "highPercent", 85)));
            try {
                cfg.basis = Basis.valueOf(ConfigJson.getString(obj, "basis", "REAL_SALES").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                cfg.basis = Basis.REAL_SALES;
            }
            cfg.adKey = KeyUtil.sanitizeBind(ConfigJson.getInt(obj, "adKey", KeyUtil.NONE));
            if (obj.has("adLines") && obj.get("adLines").isJsonArray()) {
                for (JsonElement e : obj.getAsJsonArray("adLines")) {
                    if (e.isJsonPrimitive() && cfg.adLines.size() < MAX_AD_LINES) {
                        cfg.adLines.add(clip(e.getAsString(), MAX_AD_LENGTH));
                    }
                }
            }
            cfg.adTurn = Math.max(0, ConfigJson.getInt(obj, "adTurn", 0));
            cfg.sellerWords = clip(ConfigJson.getString(obj, "sellerWords", DEFAULT_SELLER_WORDS), MAX_WORDS_LENGTH);
        }
        instance = cfg;
        PriceTooltipFeature.invalidate();
    }

    public synchronized void save() {
        JsonObject obj = new JsonObject();
        SWITCHES.save(this, obj);
        obj.addProperty("lowPercent", lowPercent);
        obj.addProperty("highPercent", highPercent);
        obj.addProperty("basis", basis.name());
        obj.addProperty("adKey", adKey);
        JsonArray lines = new JsonArray();
        adLines.forEach(lines::add);
        obj.add("adLines", lines);
        obj.addProperty("adTurn", adTurn);
        obj.addProperty("sellerWords", sellerWords);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    private static String clip(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static int clamp(int v) {
        return Math.max(MIN_PERCENT, Math.min(MAX_PERCENT, v));
    }

    public boolean isCalculator() {
        return calculator;
    }

    public void setCalculator(boolean v) {
        calculator = v;
        PriceTooltipFeature.invalidate();
    }

    public boolean isTooltipLine() {
        return tooltipLine;
    }

    public void setTooltipLine(boolean v) {
        tooltipLine = v;
        PriceTooltipFeature.invalidate();
    }

    public boolean isTradeLog() {
        return tradeLog;
    }

    public void setTradeLog(boolean v) {
        tradeLog = v;
    }

    public boolean isTradeSummary() {
        return tradeSummary;
    }

    public void setTradeSummary(boolean v) {
        tradeSummary = v;
    }

    public int getLowPercent() {
        return lowPercent;
    }

    /** The low end stops at the high end, and the high end at the low end. */
    public void setLowPercent(int v) {
        lowPercent = Math.min(clamp(v), highPercent);
        PriceTooltipFeature.invalidate();
    }

    public int getHighPercent() {
        return highPercent;
    }

    public void setHighPercent(int v) {
        highPercent = Math.max(clamp(v), lowPercent);
        PriceTooltipFeature.invalidate();
    }

    public Basis getBasis() {
        return basis;
    }

    public void setBasis(Basis v) {
        basis = v;
        PriceTooltipFeature.invalidate();
    }

    public boolean isAds() {
        return ads;
    }

    public void setAds(boolean v) {
        ads = v;
    }

    /** Send Ads: true = Auto In New Hub, false = On Keybind. Only the cheat build acts on it ({@link AutoLowballAds}). */
    public boolean isAutoSend() {
        return autoSend;
    }

    public void setAutoSend(boolean v) {
        autoSend = v;
    }

    public int getAdKey() {
        return adKey;
    }

    public void setAdKey(int v) {
        adKey = KeyUtil.sanitizeBind(v);
    }

    /** The saved ad lines in order (a blank one is skipped when sending). */
    public List<String> adLines() {
        return adLines;
    }

    public void addAdLine() {
        if (adLines.size() < MAX_AD_LINES) {
            adLines.add("");
        }
    }

    public void setAdLine(int index, String v) {
        if (index >= 0 && index < adLines.size()) {
            adLines.set(index, clip(v == null ? "" : v, MAX_AD_LENGTH));
        }
    }

    public void removeAdLine(int index) {
        if (index >= 0 && index < adLines.size()) {
            adLines.remove(index);
            if (index < adTurn) {
                adTurn--;
            }
        }
    }

    /** Index of the saved line whose turn is next; past the end starts over. */
    public int getAdTurn() {
        return adTurn;
    }

    public void setAdTurn(int v) {
        adTurn = Math.max(0, v);
    }

    public boolean isSellerHighlight() {
        return sellerHighlight;
    }

    public void setSellerHighlight(boolean v) {
        sellerHighlight = v;
    }

    /** Comma-separated words and phrases that mark a chat line as a seller's. */
    public String getSellerWords() {
        return sellerWords;
    }

    public void setSellerWords(String v) {
        sellerWords = clip(v == null ? "" : v, MAX_WORDS_LENGTH);
    }
}
