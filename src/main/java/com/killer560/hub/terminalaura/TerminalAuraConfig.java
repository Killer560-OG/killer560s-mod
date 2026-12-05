package com.killer560.hub.terminalaura;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.SkyblockGate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Terminal Aura settings, see {@link TerminalAuraFeature}. Cheat build only. */
public final class TerminalAuraConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-terminalaura.json");

    /** The slider's bounds. The top is past {@link #SAFE_RANGE}: a terminal is an armor stand, and GrimAC drew Reach past about 3.26. */
    public static final double MIN_RANGE = 0.5;
    public static final double MAX_RANGE = 4.5;

    /** The largest range measured not to draw a Reach violation. See {@link #MAX_RANGE}. */
    public static final double SAFE_RANGE =
            com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_ENTITY_REACH;

    public static final int MAX_DELAY_MS = 2000;

    /** Aura FOV bounds, 360 means any direction, which is also the default. */
    public static final int MIN_FOV = 10;
    public static final int MAX_FOV = 360;

    private static TerminalAuraConfig instance;

    private boolean enabled = false;
    /** Defaults to {@link #SAFE_RANGE}, not the slider top. */
    private double range = SAFE_RANGE;
    private int delayMs = 750;
    private boolean pauseOnMovementKeys = false;
    private boolean groundOnly = false;
    private boolean leapDelayEnabled = false;
    private double leapDelaySeconds = 0.5;
    private int fovDegrees = MAX_FOV;
    private boolean turnToTerminal = true;

    private TerminalAuraConfig() {
    }

    public static TerminalAuraConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        TerminalAuraConfig cfg = new TerminalAuraConfig();
        if (Files.exists(CONFIG_PATH)) {
            try {
                String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
                JsonObject root = JsonParser.parseString(json).getAsJsonObject();
                cfg.enabled = ConfigJson.getBool(root, "enabled", false);
                cfg.range = ConfigJson.getDouble(root, "range", SAFE_RANGE);
                cfg.delayMs = ConfigJson.getInt(root, "delayMs", 750);
                cfg.groundOnly = ConfigJson.getBool(root, "groundOnly", false);
                cfg.leapDelayEnabled = ConfigJson.getBool(root, "leapDelayEnabled", false);
                cfg.leapDelaySeconds = ConfigJson.getDouble(root, "leapDelaySeconds", 0.5);
                cfg.pauseOnMovementKeys = ConfigJson.getBool(root, "pauseOnMovementKeys", false);
                cfg.fovDegrees = ConfigJson.getInt(root, "fovDegrees", MAX_FOV);
                cfg.turnToTerminal = ConfigJson.getBool(root, "turnToTerminal", true);
            } catch (Exception ignored) {
                // Unreadable file: the per-key readers keep whatever parsed, the rest stay at defaults.
            }
        }
        instance = cfg;
    }

    public void save() {
        JsonObject root = new JsonObject();
        root.addProperty("enabled", enabled);
        root.addProperty("range", range);
        root.addProperty("delayMs", delayMs);
        root.addProperty("groundOnly", groundOnly);
        root.addProperty("leapDelayEnabled", leapDelayEnabled);
        root.addProperty("leapDelaySeconds", leapDelaySeconds);
        root.addProperty("pauseOnMovementKeys", pauseOnMovementKeys);
        root.addProperty("fovDegrees", fovDegrees);
        root.addProperty("turnToTerminal", turnToTerminal);
        ConfigJson.write(CONFIG_PATH, root);
    }

    /** False on the legit jar and outside Skyblock. */
    public boolean isEnabled() { return enabled && BuildVariant.CHEAT_FEATURES_ENABLED && SkyblockGate.allows(); }

    /** The raw stored value, for drawing the toggle's own ON/OFF label. */
    public boolean isEnabledRaw() { return enabled; }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public double getRange() { return Math.min(MAX_RANGE, Math.max(MIN_RANGE, range)); }

    public void setRange(double range) { this.range = range; }

    public int getDelayMs() { return Math.min(MAX_DELAY_MS, Math.max(0, delayMs)); }

    public void setDelayMs(int delayMs) { this.delayMs = delayMs; }

    public boolean isGroundOnly() { return groundOnly; }

    public void setGroundOnly(boolean groundOnly) { this.groundOnly = groundOnly; }

    public boolean isLeapDelayEnabled() { return leapDelayEnabled; }

    public void setLeapDelayEnabled(boolean leapDelayEnabled) { this.leapDelayEnabled = leapDelayEnabled; }

    /** Whether holding a movement key stops the aura (the key, not the velocity: {@code TerminalAuraFeature.movementKeyHeld}). */
    public boolean isPauseOnMovementKeys() { return pauseOnMovementKeys; }

    public void setPauseOnMovementKeys(boolean pauseOnMovementKeys) { this.pauseOnMovementKeys = pauseOnMovementKeys; }

    public double getLeapDelaySeconds() { return Math.min(5.0, Math.max(0.1, leapDelaySeconds)); }

    public void setLeapDelaySeconds(double leapDelaySeconds) { this.leapDelaySeconds = leapDelaySeconds; }

    /** Only terminals within this cone around where you look count; 360 is every direction (the "Aura FOV"). */
    public int getFovDegrees() { return Math.min(MAX_FOV, Math.max(MIN_FOV, fovDegrees)); }

    public void setFovDegrees(int fovDegrees) { this.fovDegrees = fovDegrees; }

    /** Turn the body (never the camera) to a terminal the look misses; without it a terminal behind you draws GrimAC Hitboxes. */
    public boolean isTurnToTerminal() { return turnToTerminal; }

    public void setTurnToTerminal(boolean turnToTerminal) { this.turnToTerminal = turnToTerminal; }
}
