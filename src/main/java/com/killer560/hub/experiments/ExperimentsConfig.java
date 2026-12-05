package com.killer560.hub.experiments;

import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Experimentation Table solver settings. */
public final class ExperimentsConfig {

    /** Bumped when a saved file needs rewriting under new meaning; written by every {@link #save()}. A file without it predates the
     *  solver/automation split and gets the one-time fix-up in {@link #load()} (no key changed, only which toggle owns it). */
    private static final int CURRENT_CONFIG_VERSION = 3;

    /** Floor of Random Delay (max): 0 turns the jitter off. */
    public static final int MIN_DELAY_MS = 0;
    public static final int MAX_DELAY_MS = 1000;
    /** Floor of Click Delay and First Click Delay, enforced by the setters, the loader and the sliders alike: below it the click path
     *  would click every client tick (20 a second). 150 ms is three ticks, what the testkit's fast Auto E-Table runs use. */
    public static final int MIN_CLICK_DELAY_MS = 150;

    // The owner's own settings are the defaults for a fresh install, a missing key and a profile reset (see load() for older files).
    // The three Superpairs skips and the Titanic purchase stay OFF by default, and an older file keeps what it says for them.
    public static final boolean DEFAULT_SUPERPAIRS_VALUABLE_ONLY = false;
    public static final boolean DEFAULT_SKIP_GRAND_EXP_BOTTLES = false;
    public static final boolean DEFAULT_SKIP_GUARDIAN_PETS = false;
    public static final boolean DEFAULT_SKIP_METAPHYSICAL_SERUMS = false;
    public static final int DEFAULT_DELAY_MS = 400;
    public static final int DEFAULT_FIRST_CLICK_DELAY_MS = 600;
    public static final int DEFAULT_RANDOM_DELAY_MAX_MS = 50;
    public static final double DEFAULT_TITANIC_MAX_PRICE = 1_000_000;
    public static final int DEFAULT_AUTO_RENEW_COUNT = 0;
    public static final int MIN_AUTO_RENEW_COUNT = 0;
    public static final int MAX_AUTO_RENEW_COUNT = 3;
    public static final double MIN_TITANIC_MAX_PRICE = 0;
    public static final double MAX_TITANIC_MAX_PRICE = 3_000_000;
    // Explore Before Claiming, its value threshold and T7 Drops First: all off by default, so a default install plays Superpairs as before.
    public static final boolean DEFAULT_SUPERPAIRS_EXPLORE_FIRST = false;
    public static final boolean DEFAULT_SUPERPAIRS_T7_FIRST = false;
    public static final double MIN_SUPERPAIRS_SKIP_VALUE = 0;
    public static final double MAX_SUPERPAIRS_SKIP_VALUE = 3_000_000;
    public static final double SUPERPAIRS_SKIP_VALUE_STEP = 100_000;
    public static final double DEFAULT_SUPERPAIRS_SKIP_VALUE = 1_000_000;
    /** The First Click Delay slider needs a ceiling: 3 s is three times the default, and a saved value above it loads clamped. */
    public static final int MAX_FIRST_CLICK_DELAY_MS = 3000;
    /** Every delay slider in the Auto E-Table section moves in steps of this many ms. */
    public static final int DELAY_STEP_MS = 50;

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-experiments.json");

    private static ExperimentsConfig instance;

    /** The SOLVER: slot highlighting, game-state observation, click protection. Independent of {@link #isAutonomousMode()}, so the solver
     *  can run with no automation, the automation with no highlights, or both. */
    private boolean enabled = false;
    private boolean superpairsEnabled = true;
    /** Superpairs Overview HUD: found rewards and powerups, undiscovered pairs and powerups, beside the board. ON by default. */
    private boolean superpairsHudEnabled = true;
    /** false (default) = pair every revealed match; true = skip the plain "Experience" reward tiles (a dye-family item, see
     *  {@link ExperimentSolver#isValuablePair}), since Superpairs clicks are limited, so they go to the other pairs. */
    private boolean superpairsValuableOnly = DEFAULT_SUPERPAIRS_VALUABLE_ONLY;
    /** Never pair a Grand Experience Bottle (Titanics still paired). */
    private boolean skipGrandExpBottles = DEFAULT_SKIP_GRAND_EXP_BOTTLES;
    /** Never pair a Guardian pet, any rarity. */
    private boolean skipGuardianPets = DEFAULT_SKIP_GUARDIAN_PETS;
    /** Never pair a Metaphysical Serum. */
    private boolean skipMetaphysicalSerums = DEFAULT_SKIP_METAPHYSICAL_SERUMS;
    /** Superpairs leaves every reward worth no more than {@link #superpairsSkipValueCoins} until the board is known (the point the
     *  skipped kinds wait for), then goes back for them. */
    private boolean superpairsExploreFirst = DEFAULT_SUPERPAIRS_EXPLORE_FIRST;
    /** With {@link #superpairsExploreFirst}: a reward worth more than this is claimed at once. 0-3,000,000 in steps
     *  of 100,000. */
    private double superpairsSkipValueCoins = DEFAULT_SUPERPAIRS_SKIP_VALUE;
    /** A T7 book (an enchant at its true max of VII, Enchant Colors' Perfect tier) is claimed before anything but the Nadeshiko Dye,
     *  and nothing else is claimed until it is. The dye always comes first, on or off ({@code ExperimentSolver#isPriorityDye}). */
    private boolean superpairsT7First = DEFAULT_SUPERPAIRS_T7_FIRST;
    private int delayMs = DEFAULT_DELAY_MS;
    /** The AUTOMATION ("Auto E-Table"): opens Chronomatron/Ultrasequencer, picks the highest tier, clicks the puzzles, claims rewards
     *  and buys renews, so it can run AFK. An independent toggle (JSON key {@code "autonomousMode"}, default off); does not require {@code enabled}. */
    private boolean autonomousMode = false;
    /** Extra one-time wait before the first click of EACH newly revealed round in Chronomatron/Ultrasequencer only (see
     *  {@link ExperimentSolver}); no other click is affected. */
    private int firstClickDelayMs = DEFAULT_FIRST_CLICK_DELAY_MS;
    private ExperimentStopStrategy stopStrategy = ExperimentStopStrategy.MAX_CLICKS;
    /** Only while autonomousMode is on: blocks the player's own mouse/keyboard input to container screens so a stray click cannot interfere.
     *  The mod's synthetic clicks go through MultiPlayerGameMode.handleContainerInput(...) and are never affected. */
    private boolean blockInputEnabled = false;
    /** How many "Renew Experiments" charges to buy per day, 0-3 (Hypixel's "You've renewed N/3 charges today!" cap); 0 (default) never buys. */
    private int autoRenewCount = DEFAULT_AUTO_RENEW_COUNT;
    /** Max Bazaar buy price (coins) autonomous mode pays to instantly buy a Titanic Experience Bottle when the table's "Missing experience?"
     *  prompt shows; 0 never buys. Default 1,000,000, capped at 3,000,000. */
    private double titanicMaxPriceCoins = DEFAULT_TITANIC_MAX_PRICE;
    /** Random extra delay (0-1000 ms) added on top of the fixed delay of every click the mod performs; 0 disables it, default 50 ms.
     *  It only ever ADDS time: the gap between two clicks is at least Click Delay whatever the jitter draws (see ExperimentsFeature). */
    private int randomDelayMaxMs = DEFAULT_RANDOM_DELAY_MAX_MS;
    /** Autonomous mode only: before starting or resuming a run, back out to {@code /pets}, equip the best owned Guardian (highest
     *  rarity, then level), then reopen the table, once per run. ON by default; a saved file keeps what it says. */
    private boolean autoSwapGuardianPet = true;
    /** Solver Only mode only: while on (default), a manual click on the wrong Chronomatron/Ultrasequencer slot is swallowed (see
     *  {@link ExperimentsFeature#shouldBlockManualMisclick}); Shift always bypasses it. This toggle controls whether the protection exists. */
    private boolean clickProtectionEnabled = true;
    /** Sends a client-side chat message once the max-clicks threshold (the same "Chain of N:"/"Series of N:" lore detection as
     *  Autonomous mode's MAX_CLICKS stop) is reached, in Solver Only and Autonomous mode, and for Superpairs when "Remaining Clicks"
     *  hits 0. Local chat plus a UI sound only, so default ON. */
    private boolean notifyMaxClicksReached = true;
    /** Experimentation Table profit tracker (see {@link ExperimentsProfitTracker}): observational logging of claimed rewards/XP/Bits,
     *  independent of the solver toggle. ON by default. */
    private boolean profitTrackerEnabled = false;
    /** Superpairs' flat 1000 ms confirm timeout is extended by however long the server stalls while a click waits (see
     *  {@code ExperimentSolver#superpairsConfirmTimeoutMs} and {@link com.killer560.hub.util.ServerLag}); with no lag it changes nothing. */
    private boolean superpairsAdaptiveTimeout = false;

    private ExperimentsConfig() {
    }

    public static ExperimentsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** Loads, then tells FeatureBits a gated setting may have changed (profile apply reloads every config). */
    public static void load() {
        load0();
        com.killer560.hub.util.FeatureBits.changed();
    }

    /** The stored switch alone (no Skyblock Only gate): a FeatureBits gate. */
    public boolean isProfitTrackerEnabledRaw() {
        return profitTrackerEnabled;
    }

    /** The plain on/off settings: key, default, and how to read and write the field. */
    private static final BoolFields<ExperimentsConfig> BOOLS = new BoolFields<ExperimentsConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("superpairsEnabled", true, c -> c.superpairsEnabled, (c, v) -> c.superpairsEnabled = v)
            .add("superpairsHudEnabled", true, c -> c.superpairsHudEnabled, (c, v) -> c.superpairsHudEnabled = v)
            .add("autonomousMode", false, c -> c.autonomousMode, (c, v) -> c.autonomousMode = v)
            .add("blockInputEnabled", false, c -> c.blockInputEnabled, (c, v) -> c.blockInputEnabled = v)
            .add("autoSwapGuardianPet", true, c -> c.autoSwapGuardianPet, (c, v) -> c.autoSwapGuardianPet = v)
            .add("clickProtectionEnabled", true, c -> c.clickProtectionEnabled, (c, v) -> c.clickProtectionEnabled = v)
            .add("notifyMaxClicksReached", true, c -> c.notifyMaxClicksReached, (c, v) -> c.notifyMaxClicksReached = v)
            .add("profitTrackerEnabled", false, c -> c.profitTrackerEnabled, (c, v) -> c.profitTrackerEnabled = v)
            .add("superpairsAdaptiveTimeout", false, c -> c.superpairsAdaptiveTimeout, (c, v) -> c.superpairsAdaptiveTimeout = v);

    private static void load0() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new ExperimentsConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            int version = ConfigJson.getInt(obj, "configVersion", 0);
            // Each key is read on its own and falls back to its default when missing or not a value of the right kind, so one bad hand-edited
            // value (e.g. "delayMs": "fast") cannot throw out the whole file.
            ExperimentsConfig cfg = new ExperimentsConfig();
            BOOLS.load(cfg, obj);
            cfg.superpairsValuableOnly = ConfigJson.getBool(obj, "superpairsValuableOnly", DEFAULT_SUPERPAIRS_VALUABLE_ONLY);
            cfg.skipGrandExpBottles = ConfigJson.getBool(obj, "skipGrandExpBottles", DEFAULT_SKIP_GRAND_EXP_BOTTLES);
            cfg.skipGuardianPets = ConfigJson.getBool(obj, "skipGuardianPets", DEFAULT_SKIP_GUARDIAN_PETS);
            cfg.skipMetaphysicalSerums = ConfigJson.getBool(obj, "skipMetaphysicalSerums", DEFAULT_SKIP_METAPHYSICAL_SERUMS);
            cfg.superpairsExploreFirst = ConfigJson.getBool(obj, "superpairsExploreFirst", DEFAULT_SUPERPAIRS_EXPLORE_FIRST);
            cfg.superpairsSkipValueCoins = snapSkipValue(
                    ConfigJson.getDouble(obj, "superpairsSkipValueCoins", DEFAULT_SUPERPAIRS_SKIP_VALUE));
            cfg.superpairsT7First = ConfigJson.getBool(obj, "superpairsT7First", DEFAULT_SUPERPAIRS_T7_FIRST);
            cfg.delayMs = clampInt(obj, "delayMs", DEFAULT_DELAY_MS, MIN_CLICK_DELAY_MS, MAX_DELAY_MS);
            cfg.firstClickDelayMs = clampInt(obj, "firstClickDelayMs", DEFAULT_FIRST_CLICK_DELAY_MS,
                    MIN_CLICK_DELAY_MS, MAX_FIRST_CLICK_DELAY_MS);
            cfg.stopStrategy = ConfigJson.getEnum(obj, "stopStrategy", ExperimentStopStrategy.class, ExperimentStopStrategy.MAX_CLICKS);
            cfg.autoRenewCount = clampInt(obj, "autoRenewCount", DEFAULT_AUTO_RENEW_COUNT, MIN_AUTO_RENEW_COUNT, MAX_AUTO_RENEW_COUNT);
            double titanic = ConfigJson.getDouble(obj, "titanicMaxPriceCoins", DEFAULT_TITANIC_MAX_PRICE);
            cfg.titanicMaxPriceCoins = Math.max(MIN_TITANIC_MAX_PRICE, Math.min(MAX_TITANIC_MAX_PRICE, titanic));
            cfg.randomDelayMaxMs = clampInt(obj, "randomDelayMaxMs", DEFAULT_RANDOM_DELAY_MAX_MS, MIN_DELAY_MS, MAX_DELAY_MS);
            // One-time fix-up for a file written before the solver/automation split: "enabled: false" then meant the WHOLE feature was off and
            // "autonomousMode" a dead leftover, so it would come back with the automation newly live. Keyed off the version so it runs once;
            // every load would couple the two toggles again and undo "solver off, automation on".
            if (version < 1 && !cfg.enabled) {
                cfg.autonomousMode = false;
            }
            // Version 2: the owner's delays became the defaults. A file below it gets the new default for every delay still at the OLD default
            // (never chosen) and keeps the ones its owner changed. Skips are not migrated; the delay floor is enforced by clampInt.
            if (version < 2) {
                if (clampInt(obj, "delayMs", OLD_DEFAULT_DELAY_MS, 0, MAX_DELAY_MS) == OLD_DEFAULT_DELAY_MS) {
                    cfg.delayMs = DEFAULT_DELAY_MS;
                }
                if (clampInt(obj, "firstClickDelayMs", OLD_DEFAULT_FIRST_CLICK_DELAY_MS, 0, MAX_FIRST_CLICK_DELAY_MS)
                        == OLD_DEFAULT_FIRST_CLICK_DELAY_MS) {
                    cfg.firstClickDelayMs = DEFAULT_FIRST_CLICK_DELAY_MS;
                }
                if (clampInt(obj, "randomDelayMaxMs", 0, MIN_DELAY_MS, MAX_DELAY_MS) == 0) {
                    cfg.randomDelayMaxMs = DEFAULT_RANDOM_DELAY_MAX_MS;
                }
            }
            // Version 3: the price defaults to 1,000,000. A file below it holding 0 got that from the old default, so it moves once; a 0 set on
            // the version-3 file stays.
            if (version < 3 && ConfigJson.getDouble(obj, "titanicMaxPriceCoins", 0) <= 0) {
                cfg.titanicMaxPriceCoins = DEFAULT_TITANIC_MAX_PRICE;
            }
            instance = cfg;
        } catch (Exception e) {
            instance = new ExperimentsConfig();
        }
    }

    /** The delay defaults before version 2, for {@link #load()}'s version-2 step only. */
    private static final int OLD_DEFAULT_DELAY_MS = 200;
    private static final int OLD_DEFAULT_FIRST_CLICK_DELAY_MS = 1000;

    /** An int setting clamped to {@code [min, max]}; {@code def} when missing, not a number, or NaN. Read as a double so an
     *  out-of-range number clamps instead of overflowing an int. */
    private static int clampInt(JsonObject obj, String key, int def, int min, int max) {
        double v = ConfigJson.getDouble(obj, key, def);
        return (int) Math.max(min, Math.min(max, Math.round(v)));
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("configVersion", CURRENT_CONFIG_VERSION);
        BOOLS.save(this, obj);
        obj.addProperty("superpairsValuableOnly", superpairsValuableOnly);
        obj.addProperty("skipGrandExpBottles", skipGrandExpBottles);
        obj.addProperty("skipGuardianPets", skipGuardianPets);
        obj.addProperty("skipMetaphysicalSerums", skipMetaphysicalSerums);
        obj.addProperty("superpairsExploreFirst", superpairsExploreFirst);
        obj.addProperty("superpairsSkipValueCoins", superpairsSkipValueCoins);
        obj.addProperty("superpairsT7First", superpairsT7First);
        obj.addProperty("delayMs", delayMs);
        obj.addProperty("firstClickDelayMs", firstClickDelayMs);
        obj.addProperty("stopStrategy", stopStrategy.name());
        obj.addProperty("autoRenewCount", autoRenewCount);
        obj.addProperty("titanicMaxPriceCoins", titanicMaxPriceCoins);
        obj.addProperty("randomDelayMaxMs", randomDelayMaxMs);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** @return whether the SOLVER (highlights, observation, click protection) is on; it does not gate the automation, see {@link #isAutonomousMode()}. */
    public boolean isEnabled() {
        return enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isSuperpairsHudEnabled() {
        return superpairsHudEnabled;
    }

    public void setSuperpairsHudEnabled(boolean v) {
        superpairsHudEnabled = v;
    }

    public boolean isSuperpairsEnabled() {
        return superpairsEnabled;
    }

    public void setSuperpairsEnabled(boolean superpairsEnabled) {
        this.superpairsEnabled = superpairsEnabled;
    }

    public boolean isSkipGrandExpBottles() {
        return skipGrandExpBottles;
    }

    public void setSkipGrandExpBottles(boolean v) {
        this.skipGrandExpBottles = v;
    }

    public boolean isSkipGuardianPets() {
        return skipGuardianPets;
    }

    public void setSkipGuardianPets(boolean v) {
        this.skipGuardianPets = v;
    }

    public boolean isSkipMetaphysicalSerums() {
        return skipMetaphysicalSerums;
    }

    public void setSkipMetaphysicalSerums(boolean v) {
        this.skipMetaphysicalSerums = v;
    }

    public boolean isSuperpairsExploreFirst() {
        return superpairsExploreFirst;
    }

    public void setSuperpairsExploreFirst(boolean v) {
        this.superpairsExploreFirst = v;
    }

    public double getSuperpairsSkipValueCoins() {
        return superpairsSkipValueCoins;
    }

    /** Clamped to 0..3,000,000 and snapped to the nearest 100,000. */
    public void setSuperpairsSkipValueCoins(double v) {
        this.superpairsSkipValueCoins = snapSkipValue(v);
    }

    /** {@code v} clamped to 0..3,000,000 and snapped to a multiple of 100,000; NaN gives the default. */
    public static double snapSkipValue(double v) {
        if (Double.isNaN(v)) {
            return DEFAULT_SUPERPAIRS_SKIP_VALUE;
        }
        double snapped = Math.round(v / SUPERPAIRS_SKIP_VALUE_STEP) * SUPERPAIRS_SKIP_VALUE_STEP;
        return Math.max(MIN_SUPERPAIRS_SKIP_VALUE, Math.min(MAX_SUPERPAIRS_SKIP_VALUE, snapped));
    }

    public boolean isSuperpairsT7First() {
        return superpairsT7First;
    }

    public void setSuperpairsT7First(boolean v) {
        this.superpairsT7First = v;
    }

    public boolean isSuperpairsValuableOnly() {
        return superpairsValuableOnly;
    }

    public void setSuperpairsValuableOnly(boolean superpairsValuableOnly) {
        this.superpairsValuableOnly = superpairsValuableOnly;
    }

    public int getDelayMs() {
        return delayMs;
    }

    public void setDelayMs(int delayMs) {
        this.delayMs = Math.max(MIN_CLICK_DELAY_MS, Math.min(MAX_DELAY_MS, delayMs));
    }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} HERE, the one source every autonomous path checks, so the legit
     *  jar can never run Autonomous mode even with {@code autonomousMode: true} in a copied config. Also gated on Skyblock, since this toggle
     *  no longer inherits that gate from {@link #isEnabled()}. */
    public boolean isAutonomousMode() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autonomousMode
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setAutonomousMode(boolean autonomousMode) {
        this.autonomousMode = autonomousMode;
    }

    public int getFirstClickDelayMs() {
        return firstClickDelayMs;
    }

    public void setFirstClickDelayMs(int firstClickDelayMs) {
        this.firstClickDelayMs = Math.max(MIN_CLICK_DELAY_MS, Math.min(MAX_FIRST_CLICK_DELAY_MS, firstClickDelayMs));
    }

    public ExperimentStopStrategy getStopStrategy() {
        return stopStrategy;
    }

    public void setStopStrategy(ExperimentStopStrategy stopStrategy) {
        this.stopStrategy = stopStrategy;
    }

    public boolean isBlockInputEnabled() {
        return blockInputEnabled;
    }

    public void setBlockInputEnabled(boolean blockInputEnabled) {
        this.blockInputEnabled = blockInputEnabled;
    }

    public int getAutoRenewCount() {
        return autoRenewCount;
    }

    public void setAutoRenewCount(int autoRenewCount) {
        this.autoRenewCount = Math.max(MIN_AUTO_RENEW_COUNT, Math.min(MAX_AUTO_RENEW_COUNT, autoRenewCount));
    }

    public double getTitanicMaxPriceCoins() {
        return titanicMaxPriceCoins;
    }

    public void setTitanicMaxPriceCoins(double titanicMaxPriceCoins) {
        this.titanicMaxPriceCoins = Math.max(MIN_TITANIC_MAX_PRICE, Math.min(MAX_TITANIC_MAX_PRICE, titanicMaxPriceCoins));
    }

    public int getRandomDelayMaxMs() {
        return randomDelayMaxMs;
    }

    public void setRandomDelayMaxMs(int randomDelayMaxMs) {
        this.randomDelayMaxMs = Math.max(MIN_DELAY_MS, Math.min(MAX_DELAY_MS, randomDelayMaxMs));
    }

    public boolean isAutoSwapGuardianPet() {
        return autoSwapGuardianPet;
    }

    public void setAutoSwapGuardianPet(boolean autoSwapGuardianPet) {
        this.autoSwapGuardianPet = autoSwapGuardianPet;
    }

    public boolean isClickProtectionEnabled() {
        return clickProtectionEnabled;
    }

    public void setClickProtectionEnabled(boolean clickProtectionEnabled) {
        this.clickProtectionEnabled = clickProtectionEnabled;
    }

    public boolean isNotifyMaxClicksReached() {
        return notifyMaxClicksReached;
    }

    public void setNotifyMaxClicksReached(boolean notifyMaxClicksReached) {
        this.notifyMaxClicksReached = notifyMaxClicksReached;
    }

    public boolean isProfitTrackerEnabled() {
        return profitTrackerEnabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setProfitTrackerEnabled(boolean profitTrackerEnabled) {
        this.profitTrackerEnabled = profitTrackerEnabled; com.killer560.hub.util.FeatureBits.changed();
    }

    /** Gated like {@link #isAutonomousMode()}: the confirm timeout only applies to Autonomous Superpairs auto-clicking. */
    public boolean isSuperpairsAdaptiveTimeout() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && superpairsAdaptiveTimeout;
    }

    public void setSuperpairsAdaptiveTimeout(boolean superpairsAdaptiveTimeout) {
        this.superpairsAdaptiveTimeout = superpairsAdaptiveTimeout;
    }
}
