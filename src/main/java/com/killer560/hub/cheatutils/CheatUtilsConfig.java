package com.killer560.hub.cheatutils;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/**
 * Persisted settings for every Cheat Utils feature (Secret Aura, Auto GFS, Auto Ult, Auto Chocolate Factory) in
 * {@code killer560smod-cheatutils.json}. Cheat-build only: each master getter is gated on
 * {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED}, so a legit jar never runs any even from a copied
 * config. Every master toggle defaults OFF.
 */
public final class CheatUtilsConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-cheatutils.json");
    private static final Random RANDOM = new Random();

    private static CheatUtilsConfig instance;

    // ---- Secret Aura ----
    /** 4.5 blocks to the block's box: the server refuses a click beyond it (vanilla's own block-interaction limit). */
    public static final double MEASURED_MAX_REACH = com.killer560.hub.util.TurnFirst.MAX_BLOCK_REACH;

    /** 3.0 blocks for an ENTITY (vanilla's entity limit): GrimAC draws {@code Reach} from about 3.26. */
    public static final double MEASURED_MAX_ENTITY_REACH = 3.0;

    /**
     * The farthest edge distance a block-click aura (Secret Aura, Lever Aura, and every aura through TurnFirst.readyBlock)
     * SENDS a click from, 0.02 inside {@link #MEASURED_MAX_REACH}: GrimAC's RotationPlace flagged a level/above click at
     * exactly 4.50 (clean at 4.48). The sliders still end at 4.5; this is where a click is held back.
     */
    public static final double CLICK_REACH = com.killer560.hub.util.TurnFirst.CLICK_REACH;

    /** {@code range} held to {@link #CLICK_REACH}. */
    public static double clickRange(double range) {
        return com.killer560.hub.util.TurnFirst.clickRange(range);
    }

    public static final double MIN_AURA_RANGE = 2.1;
    public static final double MAX_AURA_RANGE = MEASURED_MAX_REACH;
    /**
     * Skull Range is measured like every other aura range, eye to the block's edge. An old center-measured
     * "auraSkullRange" is read once by {@link #skullFromCenterRange}.
     */
    public static final double MAX_AURA_SKULL_RANGE = MEASURED_MAX_REACH;
    public static final int MIN_AURA_COOLDOWN_MS = 50;
    public static final int MAX_AURA_COOLDOWN_MS = 2000;

    private boolean secretAuraEnabled = false;
    private boolean auraChests = true;
    private boolean auraLevers = true;
    private boolean auraEssence = true;
    /** Redstone Key skulls, clicked at the skull range too. */
    private boolean auraRedstoneKey = true;
    /** Once a Redstone Key is found, put it on the room's redstone block. */
    private boolean auraPlaceRedstoneKey = true;
    /** "In Boss" in the Secret Aura tab: with Secret Aura on, the aura also clicks the other F7 P3 levers. The Lever Aura
     *  (Lights Device, S2 section levers) works whenever it is on; its old switch migrates here (see LeverAuraConfig). */
    private boolean auraBossLevers = false;
    // Capped at the measured maximum: past 4.5 the server refuses the click.
    private double auraRange = MEASURED_MAX_REACH;
    private double auraSkullRange = MAX_AURA_SKULL_RANGE;  // eye to the block's edge
    private int auraCooldownMs = 150;
    private boolean auraSwing = true;
    /** Secret and Lever Aura never turn for a click (flags Grim); default OFF = turn first (zero flags). */
    private boolean auraNoRotate = false;
    /** ...and only in the boss (clear keeps turning). */
    private boolean auraNoRotateBossOnly = false;
    private boolean auraPauseWhileSneaking = true;
    /** Comma-separated; matched case-insensitively against the held item's Skyblock id and display name. */
    private String auraPauseHolding = "";

    // ---- Auto GFS (+) ----
    public static final int MIN_GFS_THRESHOLD_PERCENT = 5;
    public static final int MAX_GFS_THRESHOLD_PERCENT = 95;
    public static final int MIN_GFS_INTERVAL_SEC = 5;
    public static final int MAX_GFS_INTERVAL_SEC = 60;

    private boolean autoGfsEnabled = false;
    private boolean gfsPearls = false;
    private boolean gfsLeaps = false;
    private boolean gfsSuperbooms = false;
    private boolean gfsJerries = false;
    private int gfsThresholdPercent = 50;
    private int gfsIntervalSec = 20;
    private boolean gfsSkipIfNone = true; // `if (current == 0) return`
    // Off by default, so Auto GFS works anywhere in Skyblock/p3sim until opted in.
    private boolean gfsDungeonKuudraOnly = false;

    // ---- Auto Ult (CHEAT block) ----
    private boolean autoUltEnabled = false;
    private boolean ultMaxorEnraged = true;
    private boolean ultGoldorFactory = true;
    /** "AUTO" = read own class from the tab list; otherwise a {@link com.killer560.hub.dungeonclass.DungeonClass} name. */
    private String ultClassOverride = "AUTO";
    /** Which of your classes Auto Ult fires for; Healer and Tank by default. */
    private final java.util.EnumSet<com.killer560.hub.dungeonclass.DungeonClass> ultClasses = java.util.EnumSet.of(
            com.killer560.hub.dungeonclass.DungeonClass.HEALER, com.killer560.hub.dungeonclass.DungeonClass.TANK);
    /** Healer: Wish during the clear when a teammate's sidebar health turns red; never while Wish is on cooldown. */
    private boolean wishOnClear = false;

    // ---- Auto Chocolate Factory ----
    public static final int MIN_CF_DELAY_MS = 50;
    public static final int MAX_CF_DELAY_MS = 1500;
    public static final int MIN_CF_UPGRADE_DELAY_MS = 300;
    public static final int MAX_CF_UPGRADE_DELAY_MS = 2000;

    private boolean chocolateEnabled = false;
    private boolean cfClickCookie = true;
    private boolean cfAutoUpgrade = false;
    private boolean cfClaimStrays = false;
    private boolean cfAutoTimeTower = false;
    private int cfMinDelayMs = 150;
    private int cfMaxDelayMs = 250;
    private int cfUpgradeDelayMs = 500;

    private CheatUtilsConfig() {
    }

    public static CheatUtilsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** The old Skull Range (eye to block CENTER, default 4.7) as an edge range: untouched 4.7 is the new default, a lowered one loses the 0.5 from center to edge. */
    static double skullFromCenterRange(double old) {
        return old >= 4.7 - 1e-9 ? MAX_AURA_SKULL_RANGE : old - 0.5;
    }

    public static void load() {
        CheatUtilsConfig cfg = new CheatUtilsConfig();
        if (Files.exists(CONFIG_PATH)) {
            try {
                JsonObject o = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();

                cfg.secretAuraEnabled = bool(o, "secretAuraEnabled", false);
                cfg.auraChests = bool(o, "auraChests", true);
                cfg.auraLevers = bool(o, "auraLevers", true);
                cfg.auraEssence = bool(o, "auraEssence", true);
                cfg.auraRedstoneKey = bool(o, "auraRedstoneKey", true);
                cfg.auraPlaceRedstoneKey = bool(o, "auraPlaceRedstoneKey", true);
                cfg.auraBossLevers = bool(o, "auraBossLevers", false);
                cfg.setAuraRange(ConfigJson.getDouble(o, "auraRange", 6.2));
                cfg.setAuraSkullRange(o.has("auraSkullEdgeRange") ? ConfigJson.getDouble(o, "auraSkullEdgeRange", MAX_AURA_SKULL_RANGE)
                        : skullFromCenterRange(ConfigJson.getDouble(o, "auraSkullRange", 4.7)));
                cfg.setAuraCooldownMs(integer(o, "auraCooldownMs", 150));
                cfg.auraSwing = bool(o, "auraSwing", true);
                cfg.auraNoRotate = bool(o, "auraNoRotate", false);
                cfg.auraNoRotateBossOnly = bool(o, "auraNoRotateBossOnly", false);
                cfg.auraPauseWhileSneaking = bool(o, "auraPauseWhileSneaking", true);
                cfg.auraPauseHolding = str(o, "auraPauseHolding", "");

                cfg.autoGfsEnabled = bool(o, "autoGfsEnabled", false);
                cfg.gfsPearls = bool(o, "gfsPearls", false);
                cfg.gfsLeaps = bool(o, "gfsLeaps", false);
                cfg.gfsSuperbooms = bool(o, "gfsSuperbooms", false);
                cfg.gfsJerries = bool(o, "gfsJerries", false);
                cfg.setGfsThresholdPercent(integer(o, "gfsThresholdPercent", 50));
                cfg.setGfsIntervalSec(integer(o, "gfsIntervalSec", 20));
                cfg.gfsSkipIfNone = bool(o, "gfsSkipIfNone", true);
                cfg.gfsDungeonKuudraOnly = bool(o, "gfsDungeonKuudraOnly", false);

                cfg.autoUltEnabled = bool(o, "autoUltEnabled", false);
                cfg.ultMaxorEnraged = bool(o, "ultMaxorEnraged", true);
                cfg.ultGoldorFactory = bool(o, "ultGoldorFactory", true);
                cfg.ultClassOverride = normalizeUltClass(str(o, "ultClassOverride", "AUTO"));
                cfg.wishOnClear = bool(o, "wishOnClear", false);
                if (o.has("ultClasses")) {
                    cfg.ultClasses.clear();
                    for (String n : str(o, "ultClasses", "").split(",")) {
                        com.killer560.hub.dungeonclass.DungeonClass c = com.killer560.hub.dungeonclass.DungeonClass.byName(n.trim());
                        if (c != null) {
                            cfg.ultClasses.add(c);
                        }
                    }
                }

                cfg.chocolateEnabled = bool(o, "chocolateEnabled", false);
                cfg.cfClickCookie = bool(o, "cfClickCookie", true);
                cfg.cfAutoUpgrade = bool(o, "cfAutoUpgrade", false);
                cfg.cfClaimStrays = bool(o, "cfClaimStrays", false);
                cfg.cfAutoTimeTower = bool(o, "cfAutoTimeTower", false);
                cfg.cfMinDelayMs = clamp(integer(o, "cfMinDelayMs", 150), MIN_CF_DELAY_MS, MAX_CF_DELAY_MS);
                cfg.cfMaxDelayMs = Math.max(cfg.cfMinDelayMs, clamp(integer(o, "cfMaxDelayMs", 250), MIN_CF_DELAY_MS, MAX_CF_DELAY_MS));
                cfg.setCfUpgradeDelayMs(integer(o, "cfUpgradeDelayMs", 500));
            } catch (Exception e) {
                cfg = new CheatUtilsConfig();
            }
        }
        instance = cfg;
    }

    public void save() {
        JsonObject o = new JsonObject();

        o.addProperty("secretAuraEnabled", secretAuraEnabled);
        o.addProperty("auraChests", auraChests);
        o.addProperty("auraLevers", auraLevers);
        o.addProperty("auraEssence", auraEssence);
        o.addProperty("auraRedstoneKey", auraRedstoneKey);
        o.addProperty("auraPlaceRedstoneKey", auraPlaceRedstoneKey);
        o.addProperty("auraBossLevers", auraBossLevers);
        o.addProperty("auraRange", auraRange);
        o.addProperty("auraSkullEdgeRange", auraSkullRange);
        o.addProperty("auraCooldownMs", auraCooldownMs);
        o.addProperty("auraSwing", auraSwing);
        o.addProperty("auraNoRotate", auraNoRotate);
        o.addProperty("auraNoRotateBossOnly", auraNoRotateBossOnly);
        o.addProperty("auraPauseWhileSneaking", auraPauseWhileSneaking);
        o.addProperty("auraPauseHolding", auraPauseHolding);

        o.addProperty("autoGfsEnabled", autoGfsEnabled);
        o.addProperty("gfsPearls", gfsPearls);
        o.addProperty("gfsLeaps", gfsLeaps);
        o.addProperty("gfsSuperbooms", gfsSuperbooms);
        o.addProperty("gfsJerries", gfsJerries);
        o.addProperty("gfsThresholdPercent", gfsThresholdPercent);
        o.addProperty("gfsIntervalSec", gfsIntervalSec);
        o.addProperty("gfsSkipIfNone", gfsSkipIfNone);
        o.addProperty("gfsDungeonKuudraOnly", gfsDungeonKuudraOnly);

        o.addProperty("autoUltEnabled", autoUltEnabled);
        o.addProperty("ultMaxorEnraged", ultMaxorEnraged);
        o.addProperty("ultGoldorFactory", ultGoldorFactory);
        o.addProperty("ultClassOverride", ultClassOverride);
        o.addProperty("wishOnClear", wishOnClear);
        o.addProperty("ultClasses", String.join(",", ultClasses.stream().map(Enum::name).toList()));

        o.addProperty("chocolateEnabled", chocolateEnabled);
        o.addProperty("cfClickCookie", cfClickCookie);
        o.addProperty("cfAutoUpgrade", cfAutoUpgrade);
        o.addProperty("cfClaimStrays", cfClaimStrays);
        o.addProperty("cfAutoTimeTower", cfAutoTimeTower);
        o.addProperty("cfMinDelayMs", cfMinDelayMs);
        o.addProperty("cfMaxDelayMs", cfMaxDelayMs);
        o.addProperty("cfUpgradeDelayMs", cfUpgradeDelayMs);
        ConfigJson.write(CONFIG_PATH, o);
    }

    private static boolean bool(JsonObject o, String key, boolean def) {
        return ConfigJson.getBool(o, key, def);
    }

    private static int integer(JsonObject o, String key, int def) {
        return ConfigJson.getInt(o, key, def);
    }

    private static String str(JsonObject o, String key, String def) {
        String v = ConfigJson.getString(o, key, def);
        return v == null ? def : v;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static final String[] ULT_CLASS_ORDER = {"AUTO", "HEALER", "TANK", "MAGE", "ARCHER", "BERSERKER"};

    /** Unknown/blank values (hand-edit) fall back to AUTO. */
    private static String normalizeUltClass(String s) {
        if (s != null) {
            for (String c : ULT_CLASS_ORDER) {
                if (c.equalsIgnoreCase(s.trim())) {
                    return c;
                }
            }
        }
        return "AUTO";
    }

    private static boolean cheat() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED;
    }

    public boolean isSecretAuraEnabled() { return cheat() && secretAuraEnabled && com.killer560.hub.util.SkyblockGate.allows(); }
    public void setSecretAuraEnabled(boolean v) { secretAuraEnabled = v; }
    public boolean isAuraChests() { return auraChests; }
    public void setAuraChests(boolean v) { auraChests = v; }
    public boolean isAuraLevers() { return auraLevers; }
    public void setAuraLevers(boolean v) { auraLevers = v; }
    public boolean isAuraEssence() { return auraEssence; }
    public void setAuraEssence(boolean v) { auraEssence = v; }
    public boolean isAuraRedstoneKey() { return auraRedstoneKey; }
    public void setAuraRedstoneKey(boolean v) { auraRedstoneKey = v; }
    public boolean isAuraPlaceRedstoneKey() { return auraPlaceRedstoneKey; }
    public void setAuraPlaceRedstoneKey(boolean v) { auraPlaceRedstoneKey = v; }
    public boolean isAuraBossLevers() { return auraBossLevers; }
    public void setAuraBossLevers(boolean v) { auraBossLevers = v; }
    public double getAuraRange() { return auraRange; }
    public void setAuraRange(double v) { auraRange = Math.max(MIN_AURA_RANGE, Math.min(MAX_AURA_RANGE, Math.round(v * 10.0) / 10.0)); }
    public double getAuraSkullRange() { return auraSkullRange; }
    public void setAuraSkullRange(double v) { auraSkullRange = Math.max(MIN_AURA_RANGE, Math.min(MAX_AURA_SKULL_RANGE, Math.round(v * 10.0) / 10.0)); }
    public int getAuraCooldownMs() { return auraCooldownMs; }
    public void setAuraCooldownMs(int v) { auraCooldownMs = clamp(v, MIN_AURA_COOLDOWN_MS, MAX_AURA_COOLDOWN_MS); }
    public boolean isAuraSwing() { return auraSwing; }
    public void setAuraSwing(boolean v) { auraSwing = v; }
    public boolean isAuraNoRotate() { return auraNoRotate; }
    public void setAuraNoRotate(boolean v) { auraNoRotate = v; }
    public boolean isAuraNoRotateBossOnly() { return auraNoRotateBossOnly; }
    public void setAuraNoRotateBossOnly(boolean v) { auraNoRotateBossOnly = v; }
    /** True when an aura click goes on the look the server already has (no turn): No Rotate, in the boss only if asked. */
    public boolean auraSkipsTurn() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && auraNoRotate
                && (!auraNoRotateBossOnly || com.killer560.hub.livemap.LiveMapFeature.isInBoss());
    }
    public boolean isAuraPauseWhileSneaking() { return auraPauseWhileSneaking; }
    public void setAuraPauseWhileSneaking(boolean v) { auraPauseWhileSneaking = v; }
    public String getAuraPauseHolding() { return auraPauseHolding; }
    public void setAuraPauseHolding(String v) { auraPauseHolding = v == null ? "" : v; }

    public boolean isAutoGfsEnabled() { return cheat() && autoGfsEnabled && com.killer560.hub.util.SkyblockGate.allows(); }
    public void setAutoGfsEnabled(boolean v) { autoGfsEnabled = v; }
    public boolean isGfsPearls() { return gfsPearls; }
    public void setGfsPearls(boolean v) { gfsPearls = v; }
    public boolean isGfsLeaps() { return gfsLeaps; }
    public void setGfsLeaps(boolean v) { gfsLeaps = v; }
    public boolean isGfsSuperbooms() { return gfsSuperbooms; }
    public void setGfsSuperbooms(boolean v) { gfsSuperbooms = v; }
    public boolean isGfsJerries() { return gfsJerries; }
    public void setGfsJerries(boolean v) { gfsJerries = v; }
    public int getGfsThresholdPercent() { return gfsThresholdPercent; }
    public void setGfsThresholdPercent(int v) { gfsThresholdPercent = clamp(v, MIN_GFS_THRESHOLD_PERCENT, MAX_GFS_THRESHOLD_PERCENT); }
    public int getGfsIntervalSec() { return gfsIntervalSec; }
    public void setGfsIntervalSec(int v) { gfsIntervalSec = clamp(v, MIN_GFS_INTERVAL_SEC, MAX_GFS_INTERVAL_SEC); }
    public boolean isGfsSkipIfNone() { return gfsSkipIfNone; }
    public void setGfsSkipIfNone(boolean v) { gfsSkipIfNone = v; }
    public boolean isGfsDungeonKuudraOnly() { return gfsDungeonKuudraOnly; }
    public void setGfsDungeonKuudraOnly(boolean v) { gfsDungeonKuudraOnly = v; }

    public boolean isAutoUltEnabled() { return cheat() && autoUltEnabled && com.killer560.hub.util.SkyblockGate.allows(); }
    public void setAutoUltEnabled(boolean v) { autoUltEnabled = v; }
    public boolean isUltMaxorEnraged() { return ultMaxorEnraged; }
    public void setUltMaxorEnraged(boolean v) { ultMaxorEnraged = v; }
    public boolean isUltGoldorFactory() { return ultGoldorFactory; }
    public void setUltGoldorFactory(boolean v) { ultGoldorFactory = v; }
    public String getUltClassOverride() { return ultClassOverride; }
    public boolean isUltClass(com.killer560.hub.dungeonclass.DungeonClass c) { return c != null && ultClasses.contains(c); }
    public void setUltClass(com.killer560.hub.dungeonclass.DungeonClass c, boolean on) {
        if (c == null) {
            return;
        }
        if (on) {
            ultClasses.add(c);
        } else {
            ultClasses.remove(c);
        }
    }
    public boolean isWishOnClear() { return wishOnClear; }
    public void setWishOnClear(boolean v) { wishOnClear = v; }
    public void cycleUltClassOverride() {
        cycleUltClassOverride(1);
    }

    public void cycleUltClassOverride(int dir) {
        String[] order = ULT_CLASS_ORDER;
        int idx = 0;
        for (int i = 0; i < order.length; i++) {
            if (order[i].equalsIgnoreCase(ultClassOverride)) {
                idx = i;
            }
        }
        ultClassOverride = order[Math.floorMod(idx + dir, order.length)];
    }

    public boolean isChocolateEnabled() { return cheat() && chocolateEnabled && com.killer560.hub.util.SkyblockGate.allows(); }
    public void setChocolateEnabled(boolean v) { chocolateEnabled = v; }
    public boolean isCfClickCookie() { return cfClickCookie; }
    public void setCfClickCookie(boolean v) { cfClickCookie = v; }
    public boolean isCfAutoUpgrade() { return cfAutoUpgrade; }
    public void setCfAutoUpgrade(boolean v) { cfAutoUpgrade = v; }
    public boolean isCfClaimStrays() { return cfClaimStrays; }
    public void setCfClaimStrays(boolean v) { cfClaimStrays = v; }
    public boolean isCfAutoTimeTower() { return cfAutoTimeTower; }
    public void setCfAutoTimeTower(boolean v) { cfAutoTimeTower = v; }
    public int getCfMinDelayMs() { return cfMinDelayMs; }
    public void setCfMinDelayMs(int v) {
        cfMinDelayMs = clamp(v, MIN_CF_DELAY_MS, MAX_CF_DELAY_MS);
        if (cfMinDelayMs > cfMaxDelayMs) {
            cfMaxDelayMs = cfMinDelayMs;
        }
    }
    public int getCfMaxDelayMs() { return cfMaxDelayMs; }
    public void setCfMaxDelayMs(int v) {
        cfMaxDelayMs = clamp(v, MIN_CF_DELAY_MS, MAX_CF_DELAY_MS);
        if (cfMaxDelayMs < cfMinDelayMs) {
            cfMinDelayMs = cfMaxDelayMs;
        }
    }
    public int rollCfDelayMs() {
        return cfMinDelayMs >= cfMaxDelayMs ? cfMinDelayMs : cfMinDelayMs + RANDOM.nextInt(cfMaxDelayMs - cfMinDelayMs + 1);
    }
    public int getCfUpgradeDelayMs() { return cfUpgradeDelayMs; }
    public void setCfUpgradeDelayMs(int v) { cfUpgradeDelayMs = clamp(v, MIN_CF_UPGRADE_DELAY_MS, MAX_CF_UPGRADE_DELAY_MS); }
}
