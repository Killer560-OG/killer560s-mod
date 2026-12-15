package com.killer560.hub.chocolatefactory;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Chocolate Factory helper settings (the legit, one) - see {@link ChocolateFactoryHelper}.
 *  The master switch ships off, like every new feature; its parts default on so turning it on shows everything. */
public final class ChocolateFactoryConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-chocolatefactory.json");

    private static ChocolateFactoryConfig instance;

    private boolean enabled = false;
    private boolean highlightBestUpgrade = true;
    private boolean highlightStrays = true;
    private boolean strayAlert = true;
    private boolean timeTowerReminder = true;
    private boolean infoLine = true;
    /** Hoppity's Hunt egg timers HUD (legit, read-only) - see {@code egg/HoppityEggs}. */
    private boolean eggHud = true;
    /** Hoppity egg tracker: counts eggs, rabbits and duplicates per hunt (off by default). */
    private boolean eggTracker = false;
    /** The duplicate-rabbit values line: part of Egg Extra Info now, no menu row or effect; kept so a saved file keeps its value. */
    private boolean eggDupeValues = true;
    /** Egg Extra Info: the HUD's lines past the six egg timers. Off, so a fresh config shows just the six timers. */
    private boolean eggExtraInfo = false;
    /** Hide Outside Hoppity's Hunt: the egg timers HUD only while the hunt runs. */
    private boolean hideOutsideHunt = false;
    /** Hide While Busy: the egg timers HUD hides while busy (see {@code HoppityEggs.busy()}). */
    private boolean hideWhileBusy = false;
    /** Egglocator Tracer Line: the green line from the crosshair to the Egglocator's guess. The guess box and label are
     *  drawn either way. */
    private boolean eggLocatorLine = true;
    /** Egg ESP: boxes the hidden Chocolate Eggs through walls. Cheat build only, ships off. */
    private boolean eggEsp = false;
    /** Egg ESP leaves out the meals already found since their last spawn. */
    private boolean eggEspHideFound = true;
    /** The overlay's and alerts' plain switches. All off until picked, except where noted. */
    public enum Opt {
        STACK_SIZES("stackSizes"), EXTRA_TOOLTIP("extraTooltip"), COMPACT_TOOLTIP("compactTooltip"),
        COMPACT_ALWAYS("compactAlways"), TOOLTIP_MOVE("tooltipMove"), UPGRADE_WARNING("upgradeWarning"),
        UPGRADE_SOUND("upgradeSound"), INCLUDE_TOWER("includeTower"), REMINDER("reminder"),
        REMINDER_ALWAYS("reminderAlways"), REMINDER_HIDE_CHAT("reminderHideChat", true), TOWER_FULL("towerFullWarning"),
        TOWER_EXPIRY("towerExpiry"), BARN_WARNING("barnWarning"), BARN_HOPPITY_ONLY("barnHoppityOnly"),
        STRAY_FLASH("strayFlash"), STRAY_FLASH_ALL("strayFlashAll"), STRAY_BLOCK_CLOSE("strayBlockClose"),
        STRAY_REPEAT("strayRepeatSound"), STRAY_GOLDEN_ONLY("strayGoldenOnly"), STRAY_TRACKER("strayTracker"),
        STRAY_TIME("strayTime"), DUPE_TIME("dupeTime"), DUPE_TOWER_COLOR("dupeTowerColor"),
        LEADERBOARD_CHANGE("leaderboardChange"), SHOP_PRICES("shopPrices"), HITMAN_COSTS("hitmanCosts"),
        MENU_SHORTCUT("menuShortcut"), MIDDLE_CLICK("middleClick"), KEYBINDS("keybinds"), STRAY_TIMER("strayTimer"),
        STRAY_TIMER_BLOCK("strayTimerBlock"), RABBIT_FISH("rabbitFish"), HOPPITY_CALL("hoppityCall"),
        SHOP_HIGHLIGHT("hoppityShopHighlight");

        final String key;
        final boolean def;

        Opt(String key) {
            this(key, false);
        }

        Opt(String key, boolean def) {
            this.key = key;
            this.def = def;
        }
    }

    private final java.util.EnumSet<Opt> opts = java.util.EnumSet.noneOf(Opt.class);
    /** Stats panel: line order, and the lines shown (empty = the defaults). */
    private String statsOrder = "";
    private String statsShown = "";
    private int barnThreshold = 6;
    private int warnMinutes = 1;
    private int strayDing = 5;
    /** Chocolate per second as last read in the factory menu, for the duplicate values while the menu is closed. */
    private double lastCps = 0;

    private ChocolateFactoryConfig() {
        for (Opt o : Opt.values()) {
            if (o.def) {
                opts.add(o);
            }
        }
    }

    public boolean is(Opt o) {
        return opts.contains(o);
    }

    public void set(Opt o, boolean v) {
        if (v) {
            opts.add(o);
        } else {
            opts.remove(o);
        }
    }

    /** The stats panel's lines in order, shown ones only. */
    public java.util.List<CfStats.Line> statsLines() {
        return CfStats.order(statsOrder).stream().filter(this::isStatShown).toList();
    }

    public java.util.List<CfStats.Line> statsOrder() {
        return CfStats.order(statsOrder);
    }

    public boolean isStatShown(CfStats.Line l) {
        return statsShown.isEmpty() ? l.defaultOn() : ("," + statsShown + ",").contains("," + l.name() + ",");
    }

    public void setStatShown(CfStats.Line line, boolean v) {
        StringBuilder b = new StringBuilder("-");
        for (CfStats.Line l : CfStats.Line.values()) {
            if (l == line ? v : isStatShown(l)) {
                b.append(',').append(l.name());
            }
        }
        statsShown = b.toString();
    }

    public void moveStatUp(CfStats.Line line) {
        java.util.List<CfStats.Line> order = new java.util.ArrayList<>(CfStats.order(statsOrder));
        int i = order.indexOf(line);
        java.util.Collections.swap(order, i, i == 0 ? order.size() - 1 : i - 1);
        statsOrder = String.join(",", order.stream().map(Enum::name).toList());
    }

    public int barnThreshold() {
        return barnThreshold;
    }

    public void setBarnThreshold(int v) {
        barnThreshold = Math.max(0, Math.min(50, v));
    }

    public int warnMinutes() {
        return warnMinutes;
    }

    public void setWarnMinutes(int v) {
        warnMinutes = Math.max(1, Math.min(60, v));
    }

    public int strayDing() {
        return strayDing;
    }

    public void setStrayDing(int v) {
        strayDing = Math.max(0, Math.min(30, v));
    }

    public static ChocolateFactoryConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** The plain on/off settings: key, default, and how to read and write the field. */
    private static final BoolFields<ChocolateFactoryConfig> BOOLS = new BoolFields<ChocolateFactoryConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("highlightBestUpgrade", true, c -> c.highlightBestUpgrade, (c, v) -> c.highlightBestUpgrade = v)
            .add("highlightStrays", true, c -> c.highlightStrays, (c, v) -> c.highlightStrays = v)
            .add("strayAlert", true, c -> c.strayAlert, (c, v) -> c.strayAlert = v)
            .add("timeTowerReminder", true, c -> c.timeTowerReminder, (c, v) -> c.timeTowerReminder = v)
            .add("infoLine", true, c -> c.infoLine, (c, v) -> c.infoLine = v)
            .add("eggHud", true, c -> c.eggHud, (c, v) -> c.eggHud = v)
            .add("eggTracker", false, c -> c.eggTracker, (c, v) -> c.eggTracker = v)
            .add("eggExtraInfo", false, c -> c.eggExtraInfo, (c, v) -> c.eggExtraInfo = v)
            .add("hideOutsideHunt", false, c -> c.hideOutsideHunt, (c, v) -> c.hideOutsideHunt = v)
            .add("hideWhileBusy", false, c -> c.hideWhileBusy, (c, v) -> c.hideWhileBusy = v)
            .add("eggLocatorLine", true, c -> c.eggLocatorLine, (c, v) -> c.eggLocatorLine = v)
            .add("eggEsp", false, c -> c.eggEsp, (c, v) -> c.eggEsp = v)
            .add("eggEspHideFound", true, c -> c.eggEspHideFound, (c, v) -> c.eggEspHideFound = v);

    public static void load() {
        ChocolateFactoryConfig cfg = new ChocolateFactoryConfig();
        if (Files.exists(CONFIG_PATH)) {
            try {
                JsonObject o = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
                BOOLS.load(cfg, o);
                for (Opt opt : Opt.values()) {
                    cfg.set(opt, ConfigJson.getBool(o, opt.key, opt.def));
                }
                cfg.statsOrder = o.has("statsOrder") ? o.get("statsOrder").getAsString() : "";
                cfg.statsShown = o.has("statsShown") ? o.get("statsShown").getAsString() : "";
                cfg.setBarnThreshold(o.has("barnThreshold") ? o.get("barnThreshold").getAsInt() : 6);
                cfg.setWarnMinutes(o.has("warnMinutes") ? o.get("warnMinutes").getAsInt() : 1);
                cfg.setStrayDing(o.has("strayDing") ? o.get("strayDing").getAsInt() : 5);
                cfg.eggDupeValues = ConfigJson.getBool(o, "eggDupeValues", true);
                // No fallback to eggDupeValues (on in every saved file): the default is the six timers alone.
                if (o.has("lastCps") && o.get("lastCps").isJsonPrimitive()) {
                    double v = o.get("lastCps").getAsDouble();
                    cfg.lastCps = Double.isFinite(v) && v > 0 ? v : 0;
                }
            } catch (Exception e) {
                cfg = new ChocolateFactoryConfig();
            }
        }
        instance = cfg;
    }

    public void save() {
        JsonObject o = new JsonObject();
        BOOLS.save(this, o);
        for (Opt opt : Opt.values()) {
            o.addProperty(opt.key, is(opt));
        }
        o.addProperty("statsOrder", statsOrder);
        o.addProperty("statsShown", statsShown);
        o.addProperty("barnThreshold", barnThreshold);
        o.addProperty("warnMinutes", warnMinutes);
        o.addProperty("strayDing", strayDing);
        o.addProperty("eggDupeValues", eggDupeValues);
        o.addProperty("lastCps", lastCps);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** Raw switch (the tab's toggle); {@link #active()} also applies the Skyblock Only gate. */
    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean v) {
        enabled = v;
    }

    public boolean active() {
        return enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isHighlightBestUpgrade() {
        return highlightBestUpgrade;
    }

    public void setHighlightBestUpgrade(boolean v) {
        highlightBestUpgrade = v;
    }

    public boolean isHighlightStrays() {
        return highlightStrays;
    }

    public void setHighlightStrays(boolean v) {
        highlightStrays = v;
    }

    public boolean isStrayAlert() {
        return strayAlert;
    }

    public void setStrayAlert(boolean v) {
        strayAlert = v;
    }

    public boolean isTimeTowerReminder() {
        return timeTowerReminder;
    }

    public void setTimeTowerReminder(boolean v) {
        timeTowerReminder = v;
    }

    public boolean isInfoLine() {
        return infoLine;
    }

    public void setInfoLine(boolean v) {
        infoLine = v;
    }

    public boolean isEggTracker() {
        return eggTracker;
    }

    public void setEggTracker(boolean v) {
        eggTracker = v;
    }

    public boolean isHideOutsideHunt() {
        return hideOutsideHunt;
    }

    public void setHideOutsideHunt(boolean v) {
        hideOutsideHunt = v;
    }

    public boolean isHideWhileBusy() {
        return hideWhileBusy;
    }

    public void setHideWhileBusy(boolean v) {
        hideWhileBusy = v;
    }

    public boolean isEggHud() {
        return eggHud;
    }

    public void setEggHud(boolean v) {
        eggHud = v;
    }

    public boolean isEggDupeValues() {
        return eggDupeValues;
    }

    public void setEggDupeValues(boolean v) {
        eggDupeValues = v;
    }

    public boolean isEggExtraInfo() {
        return eggExtraInfo;
    }

    public void setEggExtraInfo(boolean v) {
        eggExtraInfo = v;
    }

    public boolean isEggLocatorLine() {
        return eggLocatorLine;
    }

    public void setEggLocatorLine(boolean v) {
        eggLocatorLine = v;
    }

    /** The raw Egg ESP switch; the ESP itself also needs a cheat build ({@code egg/EggEsp}). */
    public boolean isEggEsp() {
        return eggEsp;
    }

    public void setEggEsp(boolean v) {
        eggEsp = v;
    }

    public boolean isEggEspHideFound() {
        return eggEspHideFound;
    }

    public void setEggEspHideFound(boolean v) {
        eggEspHideFound = v;
    }

    public double getLastCps() {
        return lastCps;
    }

    public void setLastCps(double v) {
        lastCps = Double.isFinite(v) && v > 0 ? v : 0;
    }
}
