package com.killer560.hub.i4sensors;

import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.RateMs;
import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Persisted "Sharp Shooter (i4)" settings - the i4 solver ({@link I4SolverFeature}), the always-on i4 sensors
 *  ({@link I4SensorsFeature}) and Auto i4 ({@link AutoI4Feature}, {@link I4AutoMask}). Every setting loads and
 *  saves. Automation defaults OFF; only harmless sub-options (mode, weapon, order, rotation time) have
 *  non-off defaults. The old "enabled" key (Verbose Sensor Logging, removed 2026-09-14) is still read and
 *  written back unchanged so an existing config round-trips, but nothing uses it any more. */
public final class I4SensorsConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-i4sensors.json");

    // killer560 (2026-09-14): "Add a slider to adjust how fast it rotates" - 0-400ms, used in Rotate mode even
    // with Predictions on (the reference forces 170ms there; that override is gone).
    public static final int MAX_ROTATION_TIME_MS = 400;
    /** Prefire Lead slider range: how long before P3's expected start Auto i4 begins prefiring. */
    public static final int MAX_PREFIRE_LEAD_MS = 3000;

    public enum Weapon {
        TERMINATOR("Terminator", "TERMINATOR", "Terminator", 3),
        MACHINE_GUN_SHORTBOW("Machine Gun Shortbow", "MACHINE_GUN_BOW", "Machine Gun Shortbow", 1);

        public final String label;
        /** Real Skyblock ids from Hypixel's own items resource (hypixelskyblock.minecraft.wiki infobox agrees). */
        public final String skyblockId;
        public final String nameFallback;
        /** Arrows one shot fires without Hydra Strike (wiki: Terminator 3, Machine Gun Shortbow 1). */
        public final int baseArrows;

        Weapon(String label, String skyblockId, String nameFallback, int baseArrows) {
            this.label = label;
            this.skyblockId = skyblockId;
            this.nameFallback = nameFallback;
            this.baseArrows = baseArrows;
        }
    }

    public enum DeathItem {
        BONZO("Bonzo"), SPIRIT("Spirit"), PHOENIX("Phoenix");

        public final String label;

        DeathItem(String label) {
            this.label = label;
        }
    }

    /**
     * The orderings the tab's Order button cycles through. killer560 (2026-09-21): "the mask swap also will
     * always prioritize the phoenix first then going to the other mask" - so Phoenix is fixed at the front and
     * the only choice left is which mask follows it. {@link I4AutoMask#swapOrder} re-pins Phoenix anyway, so a
     * hand-edited config cannot demote it.
     */
    public static final List<List<DeathItem>> ORDERS = List.of(
            List.of(DeathItem.PHOENIX, DeathItem.SPIRIT, DeathItem.BONZO),
            List.of(DeathItem.PHOENIX, DeathItem.BONZO, DeathItem.SPIRIT));

    /** The 6-entry table this setting used before Phoenix was pinned first, kept only so an existing saved
     *  {@code maskOrderIndex} keeps his Spirit-vs-Bonzo preference instead of silently resetting. */
    private static final List<List<DeathItem>> LEGACY_ORDERS = List.of(
            List.of(DeathItem.BONZO, DeathItem.SPIRIT, DeathItem.PHOENIX),
            List.of(DeathItem.BONZO, DeathItem.PHOENIX, DeathItem.SPIRIT),
            List.of(DeathItem.SPIRIT, DeathItem.BONZO, DeathItem.PHOENIX),
            List.of(DeathItem.SPIRIT, DeathItem.PHOENIX, DeathItem.BONZO),
            List.of(DeathItem.PHOENIX, DeathItem.BONZO, DeathItem.SPIRIT),
            List.of(DeathItem.PHOENIX, DeathItem.SPIRIT, DeathItem.BONZO));

    /** Bumped whenever {@link #ORDERS} changes shape, so {@code maskOrderIndex} is read against the right table. */
    private static final int MASK_ORDER_VERSION = 2;

    private static I4SensorsConfig instance;

    private boolean legacyVerboseEnabled = false;
    private boolean solverEnabled = false;
    // Aim marker color (2026-09-14, killer560: the aim squares were "almost impossible to see") - user-pickable;
    // bright cyan contrasts with the purple glass and gray wall. Hit targets stay orange.
    // Neon yellow (2026-09-14, killer560: "super bright color and really noticeable") - yellow is purple's
    // complement, so it pops hardest against the i4 wall's purple glass. Cyan was the previous default.
    public static final int DEFAULT_SOLVER_COLOR = 0xFFFFFF00;
    private static final int PREVIOUS_DEFAULT_SOLVER_COLOR = 0xFF00FFFF;
    private int solverColor = DEFAULT_SOLVER_COLOR;
    /** Correct (hit) blocks: filled in this color; the old fixed orange is the default. */
    public static final int DEFAULT_HIT_COLOR = 0xFFFF8000;
    private int solverHitColor = DEFAULT_HIT_COLOR;
    private boolean solverShowPredictions = false;
    private boolean autoI4Enabled = false;
    // Same Rotate / No Rotate split as Simon Says (killer560's own request, 2026-09-14): Rotate turns the
    // real camera to each target before shooting; No Rotate aims server-side only for the shot.
    private boolean autoI4Rotate = true;
    // Defaults ("Rotation Time" 170ms, "Predictions" on).
    private int autoI4RotationTimeMs = 170;
    // How long before P3's expected start (Goldor's line, 64 ticks = 3.2 s after Storm's death since SkyBlock 0.27.2,
    // TickTimersFeature.GOLDOR_START_TICKS; the default opens the window about 2.2 s after Storm's death) the
    // Terminator starts prefiring the device (killer560, 2026-10-06: "a little bit before it starts").
    private int autoI4PrefireLeadMs = 1000;
    private boolean autoI4Predictions = true;
    private Weapon autoI4Weapon = Weapon.TERMINATOR;
    // Terror Aim (i4terror-1116): ON by default because it acts only while Terror at 10 Hydra Strike stacks is detected;
    // without that the aim is the same as with it off.
    private boolean autoI4TerrorAim = true;
    private boolean autoSwapToBow = false;
    private boolean autoMask = false;
    private int maskOrderIndex = 0;
    // killer560 (2026-09-14): "add a shot accuracy percentage. This is the chance that it aims a little too low or
    // high missing the shot." 100 = every shot aimed exactly.
    private int shotAccuracyPercent = 100;
    // CPS range (2026-09-14, killer560: "a cps range between 1-15 that has both ends of a slider. Whenever i4 starts
    // itll pick a number from that and go +-1 or 2 each way... somewhat evenly balanced"). Default 4-6: the
    // Terminator's own cooldown swallowed shots closer than ~180ms in a real p3sim log.
    // sliderunits-1118: now a delay range in ms (the old 15 CPS top is 67 ms); old cpsMin/cpsMax keys convert on load.
    public static final int MIN_DELAY = 67;
    public static final int MAX_DELAY = RateMs.MAX;
    private int delayMin = 167;
    private int delayMax = 250;

    private I4SensorsConfig() {
    }

    public static I4SensorsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new I4SensorsConfig();
            return;
        }
        JsonObject obj;
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            obj = JsonParser.parseString(json).getAsJsonObject();
        } catch (Exception e) {
            // Only a file that does not parse at all lands here: keep a copy before a save writes defaults over it.
            ConfigJson.backupBroken(CONFIG_PATH);
            instance = new I4SensorsConfig();
            return;
        }
        // Each key on its own (ConfigJson): one malformed value falls back to its own default, the rest still load.
        I4SensorsConfig cfg = new I4SensorsConfig();
        cfg.legacyVerboseEnabled = ConfigJson.getBool(obj, "enabled", false);
        cfg.solverEnabled = ConfigJson.getBool(obj, "solverEnabled", false);
        cfg.solverColor = ConfigJson.getInt(obj, "solverColor", DEFAULT_SOLVER_COLOR);
        if (cfg.solverColor == PREVIOUS_DEFAULT_SOLVER_COLOR) {
            cfg.solverColor = DEFAULT_SOLVER_COLOR; // saved only because it was the old default, not a real pick
        }
        cfg.solverHitColor = ConfigJson.getInt(obj, "solverHitColor", DEFAULT_HIT_COLOR);
        cfg.solverShowPredictions = ConfigJson.getBool(obj, "solverShowPredictions", false);
        cfg.autoI4Enabled = ConfigJson.getBool(obj, "autoI4Enabled", false);
        cfg.autoI4Rotate = ConfigJson.getBool(obj, "autoI4Rotate", true);
        cfg.setAutoI4RotationTimeMs(ConfigJson.getInt(obj, "autoI4RotationTimeMs", 170));
        cfg.setAutoI4PrefireLeadMs(ConfigJson.getInt(obj, "autoI4PrefireLeadMs", 1000));
        cfg.autoI4Predictions = ConfigJson.getBool(obj, "autoI4Predictions", true);
        cfg.autoI4Weapon = ConfigJson.getEnum(obj, "autoI4Weapon", Weapon.class, Weapon.TERMINATOR);
        cfg.autoI4TerrorAim = ConfigJson.getBool(obj, "autoI4TerrorAim", true);
        cfg.autoSwapToBow = ConfigJson.getBool(obj, "autoSwapToBow", false);
        cfg.autoMask = ConfigJson.getBool(obj, "autoMask", false);
        cfg.setMaskOrderIndex(readMaskOrderIndex(obj));
        cfg.setShotAccuracyPercent(ConfigJson.getInt(obj, "shotAccuracyPercent", 100));
        cfg.setDelayRange(RateMs.read(obj, "delayMin", "cpsMax", 167), RateMs.read(obj, "delayMax", "cpsMin", 250));
        instance = cfg;
    }

    /** Reads {@code maskOrderIndex} against whichever {@link #ORDERS} table it was written for. */
    private static int readMaskOrderIndex(JsonObject obj) {
        int saved = ConfigJson.getInt(obj, "maskOrderIndex", 0);
        int version = ConfigJson.getInt(obj, "maskOrderVersion", 1);
        if (version >= MASK_ORDER_VERSION) {
            return saved;
        }
        List<DeathItem> old = LEGACY_ORDERS.get(Math.floorMod(saved, LEGACY_ORDERS.size()));
        return old.indexOf(DeathItem.SPIRIT) < old.indexOf(DeathItem.BONZO) ? 0 : 1;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", legacyVerboseEnabled);
        obj.addProperty("solverEnabled", solverEnabled);
        obj.addProperty("solverColor", solverColor);
        obj.addProperty("solverHitColor", solverHitColor);
        obj.addProperty("solverShowPredictions", solverShowPredictions);
        obj.addProperty("autoI4Enabled", autoI4Enabled);
        obj.addProperty("autoI4Rotate", autoI4Rotate);
        obj.addProperty("autoI4RotationTimeMs", autoI4RotationTimeMs);
        obj.addProperty("autoI4PrefireLeadMs", autoI4PrefireLeadMs);
        obj.addProperty("autoI4Predictions", autoI4Predictions);
        obj.addProperty("autoI4Weapon", autoI4Weapon.name());
        obj.addProperty("autoI4TerrorAim", autoI4TerrorAim);
        obj.addProperty("autoSwapToBow", autoSwapToBow);
        obj.addProperty("autoMask", autoMask);
        obj.addProperty("maskOrderIndex", maskOrderIndex);
        obj.addProperty("maskOrderVersion", MASK_ORDER_VERSION);
        obj.addProperty("shotAccuracyPercent", shotAccuracyPercent);
        obj.addProperty("delayMin", delayMin);
        obj.addProperty("delayMax", delayMax);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Visual only - available on both builds. */
    public int getDelayMin() {
        return delayMin;
    }

    public int getDelayMax() {
        return delayMax;
    }

    public void setDelayRange(int min, int max) {
        int lo = Math.max(MIN_DELAY, Math.min(MAX_DELAY, Math.min(min, max)));
        int hi = Math.max(MIN_DELAY, Math.min(MAX_DELAY, Math.max(min, max)));
        this.delayMin = lo;
        this.delayMax = hi;
    }

    public int getShotAccuracyPercent() {
        return shotAccuracyPercent;
    }

    public void setShotAccuracyPercent(int percent) {
        this.shotAccuracyPercent = Math.max(0, Math.min(100, percent));
    }

    public boolean isSolverEnabled() {
        return solverEnabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public int getSolverColor() {
        return solverColor;
    }

    public void setSolverColor(int solverColor) {
        this.solverColor = solverColor;
    }

    public int getSolverHitColor() {
        return solverHitColor;
    }

    public void setSolverHitColor(int color) {
        this.solverHitColor = color;
    }

    public boolean isSolverShowPredictions() {
        return solverShowPredictions;
    }

    public void setSolverShowPredictions(boolean on) {
        this.solverShowPredictions = on;
    }

    public void setSolverEnabled(boolean solverEnabled) {
        this.solverEnabled = solverEnabled;
    }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} - automatic aiming/shooting,
     *  a real macro, same pattern as Auto Solve/Auto Terminals. */
    public boolean isAutoI4Enabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoI4Enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setAutoI4Enabled(boolean autoI4Enabled) {
        this.autoI4Enabled = autoI4Enabled;
    }

    public boolean isAutoI4Rotate() {
        return autoI4Rotate;
    }

    public void setAutoI4Rotate(boolean autoI4Rotate) {
        this.autoI4Rotate = autoI4Rotate;
    }

    public int getAutoI4RotationTimeMs() {
        return autoI4RotationTimeMs;
    }

    public void setAutoI4RotationTimeMs(int ms) {
        this.autoI4RotationTimeMs = Math.max(0, Math.min(MAX_ROTATION_TIME_MS, ms));
    }

    public int getAutoI4PrefireLeadMs() {
        return autoI4PrefireLeadMs;
    }

    public void setAutoI4PrefireLeadMs(int ms) {
        this.autoI4PrefireLeadMs = Math.max(0, Math.min(MAX_PREFIRE_LEAD_MS, ms));
    }

    /** Terminator only - a Machine Gun Shortbow fires one arrow, so there is nothing to pre-fire with. */
    public boolean isAutoI4Predictions() {
        return autoI4Predictions && autoI4Weapon == Weapon.TERMINATOR;
    }

    /** The raw toggle, for the tab. */
    public boolean getAutoI4PredictionsSetting() {
        return autoI4Predictions;
    }

    public void setAutoI4Predictions(boolean autoI4Predictions) {
        this.autoI4Predictions = autoI4Predictions;
    }

    public boolean isAutoI4TerrorAim() {
        return autoI4TerrorAim;
    }

    public void setAutoI4TerrorAim(boolean autoI4TerrorAim) {
        this.autoI4TerrorAim = autoI4TerrorAim;
    }

    public Weapon getAutoI4Weapon() {
        return autoI4Weapon;
    }

    public void setAutoI4Weapon(Weapon weapon) {
        this.autoI4Weapon = weapon == null ? Weapon.TERMINATOR : weapon;
    }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} - automatic hotbar swapping. */
    public boolean isAutoSwapToBow() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoSwapToBow;
    }

    public void setAutoSwapToBow(boolean autoSwapToBow) {
        this.autoSwapToBow = autoSwapToBow;
    }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} - automatic menu clicking. */
    public boolean isAutoMask() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoMask;
    }

    public void setAutoMask(boolean autoMask) {
        this.autoMask = autoMask;
    }

    public int getMaskOrderIndex() {
        return maskOrderIndex;
    }

    public void setMaskOrderIndex(int index) {
        this.maskOrderIndex = Math.floorMod(index, ORDERS.size());
    }

    public List<DeathItem> getMaskOrder() {
        return ORDERS.get(maskOrderIndex);
    }

    public static String orderLabel(List<DeathItem> order) {
        StringBuilder sb = new StringBuilder();
        for (DeathItem item : order) {
            sb.append(sb.length() == 0 ? "" : " > ").append(item.label);
        }
        return sb.toString();
    }
}
