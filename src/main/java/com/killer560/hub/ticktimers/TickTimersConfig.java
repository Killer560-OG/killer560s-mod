package com.killer560.hub.ticktimers;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Tick Timers settings - see {@link TickTimersFeature}. Ships disabled by default. Two one-off migrations
 *  (the old Goldor Frenzy tab and the F7 Spots crush settings) run once each, guarded by their flags. */
public final class TickTimersConfig {

    private static final Logger LOGGER = ModLog.get("killer560smod-ticktimers");
    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-ticktimers.json");
    private static final Path OLD_GOLDOR_FRENZY_PATH =
            ModPaths.config("killer560smod-goldorfrenzy.json");
    private static final Path OLD_F7SPOTS_PATH =
            ModPaths.config("killer560smod-f7spots.json");

    public static final int DEFAULT_PAD_COLOR = 0xFFAA00AA;

    private static TickTimersConfig instance;

    private boolean enabled = false;
    private boolean displayInTicks = false;
    private boolean showSymbol = true;
    private boolean showPrefix = true;
    private boolean necronTimer = true;
    private boolean goldorTimer = true;
    // Shows Goldor's "Start:" countdown after Storm dies; off = only the repeating "Tick:" line.
    private boolean goldorStartTimer = false;
    // Storm's one line (StormLine). An old file without this key is ON if "stormTimer" or "padCycleTimer" was.
    private boolean stormLine = true;
    // Replaces the repeating "Tick:" countdown with how long P3 has run since Goldor's arrival line.
    private boolean goldorShowTotal = false;
    // 83 ticks from Maxor's opening line.
    private boolean maxorStartTimer = false;
    private boolean goldorFrenzyMigrated = false;
    // The HUD box is anchored on its CENTER in baseline GUI pixels; -1 = never dragged, so the old left edge is converted on use.
    private int hudCenterX = -1;

    // Pad outlines; the keys keep their old "crush" names so saved values carry over.
    private boolean crushPadHighlight = false;
    private boolean crushAllPads = false;
    private int crushPadColor = DEFAULT_PAD_COLOR;
    private boolean f7spotsCrushMigrated = false;

    private TickTimersConfig() {
    }

    public static TickTimersConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        TickTimersConfig cfg;
        if (!Files.exists(CONFIG_PATH)) {
            cfg = new TickTimersConfig();
        } else {
            TickTimersConfig parsed;
            try {
                String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
                JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
                parsed = new TickTimersConfig();
                parsed.enabled = getBool(obj, "enabled", false);
                parsed.displayInTicks = getBool(obj, "displayInTicks", false);
                parsed.showSymbol = getBool(obj, "showSymbol", true);
                parsed.showPrefix = getBool(obj, "showPrefix", true);
                parsed.necronTimer = getBool(obj, "necronTimer", true);
                parsed.goldorTimer = getBool(obj, "goldorTimer", true);
                parsed.goldorStartTimer = getBool(obj, "goldorStartTimer", false);
                parsed.stormLine = obj.has("stormLine") ? getBool(obj, "stormLine", true)
                        : getBool(obj, "stormTimer", true) || getBool(obj, "padCycleTimer", true);
                parsed.goldorShowTotal = getBool(obj, "goldorShowTotal", false);
                parsed.maxorStartTimer = getBool(obj, "maxorStartTimer", false);
                parsed.goldorFrenzyMigrated = getBool(obj, "goldorFrenzyMigrated", false);
                parsed.hudCenterX = obj.has("hudCenterX") ? obj.get("hudCenterX").getAsInt() : -1;
                parsed.crushPadHighlight = getBool(obj, "crushPadHighlight", false);
                parsed.crushAllPads = getBool(obj, "crushAllPads", false);
                parsed.crushPadColor = ConfigJson.getInt(obj, "crushPadColor", DEFAULT_PAD_COLOR);
                parsed.f7spotsCrushMigrated = getBool(obj, "f7spotsCrushMigrated", false);
            } catch (Exception e) {
                parsed = new TickTimersConfig();
            }
            cfg = parsed;
        }
        if (!cfg.goldorFrenzyMigrated) {
            boolean migrated = cfg.migrateFromGoldorFrenzy();
            cfg.goldorFrenzyMigrated = true;
            if (migrated) {
                // Save at once so it runs only once.
                cfg.save();
            }
        }
        if (!cfg.f7spotsCrushMigrated) {
            boolean migrated = cfg.migrateFromF7SpotsCrush();
            cfg.f7spotsCrushMigrated = true;
            if (migrated) {
                cfg.save();
            }
        }
        instance = cfg;
    }

    /** One-off: pulls the old Goldor Frenzy Timer tab's settings in. Its "enabled" is OR'd (never turned off) into
     *  {@link #enabled} and {@link #goldorTimer}; displayInTicks and showPrefix are not copied, they would change the
     *  other lines' format.
     *  @return true if the old file existed and was read. */
    private boolean migrateFromGoldorFrenzy() {
        JsonObject o = read(OLD_GOLDOR_FRENZY_PATH);
        if (o == null) return false;
        boolean oldEnabled = ConfigJson.getBool(o, "enabled", false);
        enabled = enabled || oldEnabled;
        goldorTimer = goldorTimer || oldEnabled;
        goldorStartTimer = ConfigJson.getBool(o, "showPreGoldor", goldorStartTimer);
        goldorShowTotal = ConfigJson.getBool(o, "showTotal", goldorShowTotal);
        LOGGER.info("[TickTimers] Migrated Goldor Frenzy Timer settings (oldEnabled={}, showTotal={}, showPreGoldor={})",
                oldEnabled, goldorShowTotal, goldorStartTimer);
        return true;
    }

    /** One-off: pulls the old F7 Spots tab's pad outline settings in; "padCycleTimer" is OR'd into the Storm line.
     *  @return true if the old file existed and was read. */
    private boolean migrateFromF7SpotsCrush() {
        JsonObject o = read(OLD_F7SPOTS_PATH);
        if (o == null) return false;
        crushPadHighlight = ConfigJson.getBool(o, "crushPadHighlight", crushPadHighlight);
        crushAllPads = ConfigJson.getBool(o, "crushAllPads", crushAllPads);
        crushPadColor = ConfigJson.getInt(o, "crushPadColor", crushPadColor);
        stormLine = stormLine || ConfigJson.getBool(o, "padCycleTimer", false);
        LOGGER.info("[TickTimers] Migrated F7 Spots pad settings (padHighlight={}, stormLine={})", crushPadHighlight,
                stormLine);
        return true;
    }

    private static JsonObject read(Path path) {
        try {
            if (!Files.exists(path)) return null;
            return JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            LOGGER.warn("[TickTimers] Failed to read {}, skipping migration", path.getFileName(), e);
            return null;
        }
    }

    private static boolean getBool(JsonObject obj, String key, boolean def) { return ConfigJson.getBool(obj, key, def); }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("displayInTicks", displayInTicks);
        obj.addProperty("showSymbol", showSymbol);
        obj.addProperty("showPrefix", showPrefix);
        obj.addProperty("necronTimer", necronTimer);
        obj.addProperty("goldorTimer", goldorTimer);
        obj.addProperty("goldorStartTimer", goldorStartTimer);
        obj.addProperty("stormLine", stormLine);
        obj.addProperty("goldorShowTotal", goldorShowTotal);
        obj.addProperty("maxorStartTimer", maxorStartTimer);
        obj.addProperty("goldorFrenzyMigrated", goldorFrenzyMigrated);
        obj.addProperty("hudCenterX", hudCenterX);
        obj.addProperty("crushPadHighlight", crushPadHighlight);
        obj.addProperty("crushAllPads", crushAllPads);
        obj.addProperty("crushPadColor", crushPadColor);
        obj.addProperty("f7spotsCrushMigrated", f7spotsCrushMigrated);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isDisplayInTicks() { return displayInTicks; }

    public void setDisplayInTicks(boolean displayInTicks) { this.displayInTicks = displayInTicks; }

    public boolean isShowSymbol() { return showSymbol; }

    public void setShowSymbol(boolean showSymbol) { this.showSymbol = showSymbol; }

    public boolean isShowPrefix() { return showPrefix; }

    public void setShowPrefix(boolean showPrefix) { this.showPrefix = showPrefix; }

    public boolean isNecronTimer() { return necronTimer; }

    public void setNecronTimer(boolean necronTimer) { this.necronTimer = necronTimer; }

    public boolean isGoldorTimer() { return goldorTimer; }

    public void setGoldorTimer(boolean goldorTimer) { this.goldorTimer = goldorTimer; }

    public boolean isGoldorStartTimer() { return goldorStartTimer; }

    public void setGoldorStartTimer(boolean goldorStartTimer) { this.goldorStartTimer = goldorStartTimer; }

    /** The HUD box's center x in baseline GUI pixels, or -1 when never set. */
    public int getHudCenterX() { return hudCenterX; }

    public void setHudCenterX(int x) { this.hudCenterX = x; }

    /** Storm's one line: lightning, then the purple pad, then the yellow pad ({@link StormLine}). */
    public boolean isStormLine() { return stormLine; }

    public void setStormLine(boolean stormLine) { this.stormLine = stormLine; }

    public boolean isGoldorShowTotal() { return goldorShowTotal; }

    public void setGoldorShowTotal(boolean goldorShowTotal) { this.goldorShowTotal = goldorShowTotal; }

    public boolean isMaxorStartTimer() { return maxorStartTimer; }

    public void setMaxorStartTimer(boolean maxorStartTimer) { this.maxorStartTimer = maxorStartTimer; }

    public boolean isCrushPadHighlightEnabled() { return crushPadHighlight; }

    public void setCrushPadHighlight(boolean crushPadHighlight) { this.crushPadHighlight = crushPadHighlight; }

    public boolean isCrushAllPads() { return crushAllPads; }

    public void setCrushAllPads(boolean crushAllPads) { this.crushAllPads = crushAllPads; }

    public int getCrushPadColor() { return crushPadColor; }

    public void setCrushPadColor(int crushPadColor) { this.crushPadColor = crushPadColor; }

}
