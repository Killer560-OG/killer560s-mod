package com.killer560.hub.lowball;

import com.google.gson.JsonObject;
import com.killer560.hub.pricetooltip.PriceTooltipFeature;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;
import java.util.Locale;

/** Settings of the Lowball Calculator and the Trade Log. Both ship disabled. */
public final class LowballConfig {

    public static final int MIN_PERCENT = 10, MAX_PERCENT = 100;

    /** What an item's market value is taken from. */
    public enum Basis {
        ITEM_VALUE("Item Value"), LOWEST_BIN("Lowest BIN"), SAFE("Lower of BIN and Average");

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
            .add("tradeSummary", true, c -> c.tradeSummary, (c, v) -> c.tradeSummary = v);

    private static LowballConfig instance;

    private boolean calculator = false;
    private boolean tooltipLine = false;
    private boolean tradeLog = false;
    private boolean tradeSummary = true;
    private int lowPercent = 70;
    private int highPercent = 85;
    private Basis basis = Basis.ITEM_VALUE;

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
                cfg.basis = Basis.valueOf(ConfigJson.getString(obj, "basis", "ITEM_VALUE").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                cfg.basis = Basis.ITEM_VALUE;
            }
        }
        instance = cfg;
        PriceTooltipFeature.invalidate();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        SWITCHES.save(this, obj);
        obj.addProperty("lowPercent", lowPercent);
        obj.addProperty("highPercent", highPercent);
        obj.addProperty("basis", basis.name());
        ConfigJson.write(CONFIG_PATH, obj);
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
}
