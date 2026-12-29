package com.killer560.hub.autopuzzles;

import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.BoolFields;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persisted "Auto Puzzles" settings - see {@link AutoPuzzlesFeature}. Real automation (clicks puzzle blocks / NPCs,
 * shoots, teleports for you), so every enable getter is gated on
 * {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} + {@link com.killer560.hub.util.SkyblockGate} and
 * everything ships OFF.
 */
public final class AutoPuzzlesConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-autopuzzles.json");

    public static final int MAX_DELAY_MS = 2000;
    public static final int DELAY_STEP_MS = 50;
    // No Shoot cooldown setting (killer560, 2026-11-30: "There shouldn't be a blaze shot cooldown. It should just
    // auto-detect how long I can go between shots based off of my current attack speed."): shots are paced by
    // util/AttackCooldown.shotReady; an old saved "shootCooldownMs" is ignored and dropped on the next save.
    // The reference IceFillSolver: slider("Delay", 2, 1, 10, 1, unit = "t").
    public static final int ICE_FILL_DELAY_MIN = 1;
    public static final int ICE_FILL_DELAY_MAX = 10;

    private static AutoPuzzlesConfig instance;

    // killer560, 2026-09-27: "Add an overall toggle to this section as well." One master switch for the whole
    // Auto Puzzles section, on top of (not instead of) each individual auto's own toggle - see #cheat below.
    private boolean autoPuzzlesMasterEnabled = false;

    private boolean autoQuizEnabled = false;
    private int quizDelayMs = 250;
    private boolean autoWeirdosEnabled = false;
    // 0 since 2026-10-16 (killer560: "make it click through them every tick if possible to make it as fast as possible
    // as the default"): the chest goes the tick it is known and in reach. A file still at the old default of 250 is moved
    // to 0 once (weirdosDelayMigrated); one set to anything else keeps it.
    static final int OLD_WEIRDOS_DELAY_DEFAULT = 250;
    private int weirdosDelayMs = 0;
    // The ThreeWeirdos auto also right-clicks the 3 "CLICK" NPC stands so they say their lines.
    private boolean weirdosTalkToNpcs = false;

    private boolean autoBlazeEnabled = false;
    private boolean autoBeamsEnabled = false;
    private boolean autoIcePathEnabled = false;
    /** How Auto Creeper Beams hits a lantern (killer560's to-do item 29, 2026-10-18): SHOOT is the original shortbow auto
     *  and stays the default; MELEE etherwarps to a spot in reach of each lantern and left-clicks it. */
    private BeamsMode autoBeamsMode = BeamsMode.SHOOT;
    // The reference Repositionable (etherwarp to a standing spot) - one opt-in toggle for every auto that uses it.
    private boolean etherwarpReposition = false;

    private boolean autoBoulderEnabled = false;
    private int boulderDelayMs = 500;
    private boolean autoWaterEnabled = false;
    private boolean autoTicTacToeEnabled = false;
    private boolean autoTeleportMazeEnabled = false;
    private boolean autoIceFillEnabled = false;
    private int iceFillDelayTicks = 2;
    /** Adaptive Ice Fill (killer560, 2026-09-21: "an option for adaptive which means it will never be able to fail by
     *  adjusting to server lag"): each hop waits for the server to confirm the tile you are on. Off by default. */
    private boolean iceFillAdaptive = false;

    // killer560, 2026-09-27: "have an option for auto secret" (Higher/Lower Blaze) - pathfinds to the room's known
    // secret once the blazes are all dead, only when Auto Blaze is also on. See AutoBlaze.
    private boolean autoBlazeSecretEnabled = false;
    // killer560, 2026-09-27: Auto Tic Tac Toe "walk toward that chest and get close enough to aura it as an
    // option as well" - only when Auto Tic Tac Toe is also on. See AutoTicTacToe.
    private boolean ticTacToeAuraChestEnabled = false;
    /**
     * "an overall toggle for that whole section" (killer560, 2026-09-27) - one switch over every piece of
     * WALKING the auto puzzles do: Water Board's start-area warp, Boulder's trip above the chest, Tic Tac Toe's
     * room spot and chest trip, Higher/Lower's walk to the secret.
     * <p>
     * Enforced in one place, {@link AutoPuzzleUtil#pathIfMapOn}, because every one of those goes through it.
     * Defaults ON so turning the setting on for the first time does not silently change what the puzzles
     * already did; off, the solvers and their clicking still work and nothing moves you.
     */
    private boolean autoPuzzlePathingEnabled = true;
    private AutoPuzzlesConfig() {
    }

    public static AutoPuzzlesConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** The plain on/off settings: key, default, and how to read and write the field. */
    private static final BoolFields<AutoPuzzlesConfig> BOOLS = new BoolFields<AutoPuzzlesConfig>()
            .add("autoPuzzlesMasterEnabled", false, c -> c.autoPuzzlesMasterEnabled, (c, v) -> c.autoPuzzlesMasterEnabled = v)
            .add("autoQuizEnabled", false, c -> c.autoQuizEnabled, (c, v) -> c.autoQuizEnabled = v)
            .add("autoWeirdosEnabled", false, c -> c.autoWeirdosEnabled, (c, v) -> c.autoWeirdosEnabled = v)
            .add("weirdosTalkToNpcs", false, c -> c.weirdosTalkToNpcs, (c, v) -> c.weirdosTalkToNpcs = v)
            .add("autoBlazeEnabled", false, c -> c.autoBlazeEnabled, (c, v) -> c.autoBlazeEnabled = v)
            .add("autoBeamsEnabled", false, c -> c.autoBeamsEnabled, (c, v) -> c.autoBeamsEnabled = v)
            .add("autoIcePathEnabled", false, c -> c.autoIcePathEnabled, (c, v) -> c.autoIcePathEnabled = v)
            .add("etherwarpReposition", false, c -> c.etherwarpReposition, (c, v) -> c.etherwarpReposition = v)
            .add("autoBoulderEnabled", false, c -> c.autoBoulderEnabled, (c, v) -> c.autoBoulderEnabled = v)
            .add("autoWaterEnabled", false, c -> c.autoWaterEnabled, (c, v) -> c.autoWaterEnabled = v)
            .add("autoTicTacToeEnabled", false, c -> c.autoTicTacToeEnabled, (c, v) -> c.autoTicTacToeEnabled = v)
            .add("autoTeleportMazeEnabled", false, c -> c.autoTeleportMazeEnabled, (c, v) -> c.autoTeleportMazeEnabled = v)
            .add("autoIceFillEnabled", false, c -> c.autoIceFillEnabled, (c, v) -> c.autoIceFillEnabled = v)
            .add("iceFillAdaptive", false, c -> c.iceFillAdaptive, (c, v) -> c.iceFillAdaptive = v)
            .add("autoBlazeSecretEnabled", false, c -> c.autoBlazeSecretEnabled, (c, v) -> c.autoBlazeSecretEnabled = v)
            .add("ticTacToeAuraChestEnabled", false, c -> c.ticTacToeAuraChestEnabled, (c, v) -> c.ticTacToeAuraChestEnabled = v)
            .add("autoPuzzlePathingEnabled", true, c -> c.autoPuzzlePathingEnabled, (c, v) -> c.autoPuzzlePathingEnabled = v);

    public static void load() {
        com.killer560.hub.util.FeatureBits.changed();
        if (!Files.exists(CONFIG_PATH)) {
            instance = new AutoPuzzlesConfig();
            return;
        }
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            AutoPuzzlesConfig cfg = new AutoPuzzlesConfig();
            BOOLS.load(cfg, obj);
            cfg.quizDelayMs = clampDelay(ConfigJson.getInt(obj, "quizDelayMs", cfg.quizDelayMs));
            cfg.weirdosDelayMs = clampDelay(ConfigJson.getInt(obj, "weirdosDelayMs", cfg.weirdosDelayMs));
            if (!ConfigJson.getBool(obj, "weirdosDelayMigrated", false) && cfg.weirdosDelayMs == OLD_WEIRDOS_DELAY_DEFAULT) {
                cfg.weirdosDelayMs = 0;
            }
            cfg.autoBeamsMode = BeamsMode.parse(ConfigJson.getString(obj, "autoBeamsMode", BeamsMode.SHOOT.name()));
            cfg.boulderDelayMs = clampDelay(ConfigJson.getInt(obj, "boulderDelayMs", cfg.boulderDelayMs));
            cfg.iceFillDelayTicks = clamp(ConfigJson.getInt(obj, "iceFillDelayTicks", cfg.iceFillDelayTicks),
                    ICE_FILL_DELAY_MIN, ICE_FILL_DELAY_MAX);
            instance = cfg;
        } catch (Exception e) {
            instance = new AutoPuzzlesConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        BOOLS.save(this, obj);
        obj.addProperty("quizDelayMs", quizDelayMs);
        obj.addProperty("weirdosDelayMs", weirdosDelayMs);
        obj.addProperty("weirdosDelayMigrated", true);
        obj.addProperty("autoBeamsMode", autoBeamsMode.name());
        obj.addProperty("boulderDelayMs", boulderDelayMs);
        obj.addProperty("iceFillDelayTicks", iceFillDelayTicks);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    private static int clampDelay(int ms) {
        return clamp(ms, 0, MAX_DELAY_MS);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    /** Not static any more - needs this instance's own {@link #autoPuzzlesMasterEnabled} (item 6, 2026-09-27). */
    private boolean cheat(boolean raw) {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoPuzzlesMasterEnabled && raw
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    /** "Add an overall toggle to this section as well" (killer560, 2026-09-27) - every individual auto below is
     *  additionally gated on this being on, same {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED}
     *  gate as the rest of the section. */
    public boolean isAutoPuzzlesMasterEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoPuzzlesMasterEnabled
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean getAutoPuzzlesMasterEnabledRaw() {
        return autoPuzzlesMasterEnabled;
    }

    public void setAutoPuzzlesMasterEnabled(boolean enabled) {
        this.autoPuzzlesMasterEnabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} and the master toggle - real automation. */
    /** The stored switches of the auto that plays {@code room}: whether its puzzle solver has to compute. */
    boolean playsRaw(String room) {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoPuzzlesMasterEnabled && switch (room) {
            case "Quiz" -> autoQuizEnabled;
            case "Three Weirdos" -> autoWeirdosEnabled;
            case "Higher Blaze" -> autoBlazeEnabled;
            case "Creeper Beams" -> autoBeamsEnabled;
            case "Ice Path" -> autoIcePathEnabled;
            case "Ice Fill" -> autoIceFillEnabled;
            case "Boulder" -> autoBoulderEnabled;
            case "Tic Tac Toe" -> autoTicTacToeEnabled;
            case "Teleport Maze" -> autoTeleportMazeEnabled;
            case "Water Board" -> autoWaterEnabled;
            default -> false;
        };
    }

    public boolean isAutoQuizEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoPuzzlesMasterEnabled && autoQuizEnabled
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setAutoQuizEnabled(boolean enabled) {
        this.autoQuizEnabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }

    public int getQuizDelayMs() {
        return quizDelayMs;
    }

    public void setQuizDelayMs(int ms) {
        this.quizDelayMs = clampDelay(ms);
    }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} and the master toggle - real automation. */
    public boolean isAutoWeirdosEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoPuzzlesMasterEnabled && autoWeirdosEnabled
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setAutoWeirdosEnabled(boolean enabled) {
        this.autoWeirdosEnabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }

    public int getWeirdosDelayMs() {
        return weirdosDelayMs;
    }

    public void setWeirdosDelayMs(int ms) {
        this.weirdosDelayMs = clampDelay(ms);
    }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} and Auto Three Weirdos itself. */
    public boolean isWeirdosTalkToNpcs() {
        return isAutoWeirdosEnabled() && weirdosTalkToNpcs;
    }

    public boolean getWeirdosTalkToNpcsRaw() {
        return weirdosTalkToNpcs;
    }

    public void setWeirdosTalkToNpcs(boolean enabled) {
        this.weirdosTalkToNpcs = enabled;
    }

    // ---- bow puzzles (Blaze / Creeper Beams / Ice Path) ----

    public boolean isAutoBlazeEnabled() {
        return cheat(autoBlazeEnabled);
    }

    public void setAutoBlazeEnabled(boolean enabled) {
        this.autoBlazeEnabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }

    public boolean isAutoBeamsEnabled() {
        return cheat(autoBeamsEnabled);
    }

    public void setAutoBeamsEnabled(boolean enabled) {
        this.autoBeamsEnabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }

    /** Auto Creeper Beams' way of hitting a lantern. Shoot (the shortbow, from the center platform) is the default. */
    public enum BeamsMode {
        SHOOT("Shoot"),
        MELEE("Melee");

        private final String label;

        BeamsMode(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        /** A saved name back to a mode; anything unknown (an older or hand-edited file) is the default, Shoot. */
        static BeamsMode parse(String name) {
            for (BeamsMode m : values()) {
                if (m.name().equalsIgnoreCase(name)) {
                    return m;
                }
            }
            return SHOOT;
        }
    }

    public BeamsMode getAutoBeamsMode() {
        return autoBeamsMode;
    }

    public void setAutoBeamsMode(BeamsMode mode) {
        this.autoBeamsMode = mode == null ? BeamsMode.SHOOT : mode;
    }

    /** True when Auto Creeper Beams melees its lanterns instead of shooting them. */
    public boolean isAutoBeamsMelee() {
        return autoBeamsMode == BeamsMode.MELEE;
    }

    public boolean isAutoIcePathEnabled() {
        return cheat(autoIcePathEnabled);
    }

    public void setAutoIcePathEnabled(boolean enabled) {
        this.autoIcePathEnabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }

    /** One switch over every walk the auto puzzles do. See the field. */
    public boolean isAutoPuzzlePathingEnabled() {
        return autoPuzzlePathingEnabled;
    }

    public void setAutoPuzzlePathingEnabled(boolean enabled) {
        this.autoPuzzlePathingEnabled = enabled;
    }

    /** "have an option for auto secret" (killer560, 2026-09-27) - only meaningful with Auto Blaze itself on. */
    public boolean isAutoBlazeSecretEnabled() {
        return isAutoBlazeEnabled() && autoBlazeSecretEnabled;
    }

    public boolean getAutoBlazeSecretEnabledRaw() {
        return autoBlazeSecretEnabled;
    }

    public void setAutoBlazeSecretEnabled(boolean enabled) {
        this.autoBlazeSecretEnabled = enabled;
    }

    /** Etherwarp repositioning (hotbar swap + sneak + AOTV) - cheat-gated; only used by an enabled auto. */
    public boolean isEtherwarpReposition() {
        return cheat(etherwarpReposition);
    }

    public boolean getEtherwarpRepositionRaw() {
        return etherwarpReposition;
    }

    public void setEtherwarpReposition(boolean enabled) {
        this.etherwarpReposition = enabled;
    }

    // ---- click puzzles (Boulder / Water Board / Tic Tac Toe) ----

    public boolean isAutoBoulderEnabled() {
        return cheat(autoBoulderEnabled);
    }

    public void setAutoBoulderEnabled(boolean enabled) {
        this.autoBoulderEnabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }

    /** Repurposed again (2026-10-06, see {@code AutoBoulder}'s class doc): with Secret Aura on, how long Auto Boulder
     *  waits at the bars - on top of one second - for the aura to take the chest before opening it itself. Same
     *  persisted field/slider so the setting isn't silently reset for anyone who had tuned it. */
    public int getBoulderDelayMs() {
        return boulderDelayMs;
    }

    public void setBoulderDelayMs(int ms) {
        this.boulderDelayMs = clampDelay(ms);
    }

    public boolean isAutoWaterEnabled() {
        return cheat(autoWaterEnabled);
    }

    /** The stored switches alone (no Skyblock Only gate): the Water Board Solver's gate. */
    public void setAutoWaterEnabled(boolean enabled) {
        this.autoWaterEnabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }

    public boolean isAutoTicTacToeEnabled() {
        return cheat(autoTicTacToeEnabled);
    }

    public void setAutoTicTacToeEnabled(boolean enabled) {
        this.autoTicTacToeEnabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }

    /** "walk towards that chest and get close enough to aura it as an option as well" (killer560, 2026-09-27) -
     *  only meaningful with Auto Tic Tac Toe itself on. */
    public boolean isTicTacToeAuraChestEnabled() {
        return isAutoTicTacToeEnabled() && ticTacToeAuraChestEnabled;
    }

    public boolean getTicTacToeAuraChestEnabledRaw() {
        return ticTacToeAuraChestEnabled;
    }

    public void setTicTacToeAuraChestEnabled(boolean enabled) {
        this.ticTacToeAuraChestEnabled = enabled;
    }

    // ---- movement puzzles (Teleport Maze / Ice Fill) ----

    public boolean isAutoTeleportMazeEnabled() {
        return cheat(autoTeleportMazeEnabled);
    }

    public void setAutoTeleportMazeEnabled(boolean enabled) {
        this.autoTeleportMazeEnabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }

    public boolean isAutoIceFillEnabled() {
        return cheat(autoIceFillEnabled);
    }

    public void setAutoIceFillEnabled(boolean enabled) {
        this.autoIceFillEnabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }

    public boolean isIceFillAdaptive() {
        return iceFillAdaptive;
    }

    public void setIceFillAdaptive(boolean v) {
        iceFillAdaptive = v;
    }

    public int getIceFillDelayTicks() {
        return iceFillDelayTicks;
    }

    public void setIceFillDelayTicks(int ticks) {
        this.iceFillDelayTicks = clamp(ticks, ICE_FILL_DELAY_MIN, ICE_FILL_DELAY_MAX);
    }
}
