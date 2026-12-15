package com.killer560.hub.simonsays;

import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.ConfigJson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Simon Says settings - see {@link SimonSaysFeature}. Ships disabled by default. */
public final class SimonSaysConfig {

    // Default colors (green/orange/red), public for the color picker's "Set Default".
    public static final int DEFAULT_FIRST_COLOR = 0xFF55FF55;
    public static final int DEFAULT_SECOND_COLOR = 0xFFFFAA00;
    public static final int DEFAULT_THIRD_COLOR = 0xFFFF5555;

    public enum Style {
        FILLED, OUTLINE, FILLED_OUTLINE
    }

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-simonsays.json");

    private static SimonSaysConfig instance;

    // Master + solver display
    private boolean enabled = false;
    private boolean solverEnabled = true;
    private Style style = Style.FILLED_OUTLINE;
    private boolean numberOverlay = true;
    private float numberScale = 1.0f;
    private int firstColor = 0xFF55FF55;
    private int secondColor = 0xFFFFAA00;
    private int thirdColor = 0xFFFF5555;
    // Not cheat-gated: it blocks a real click rather than sending one. Shift always overrides it.
    private boolean preventMisclicksEnabled = false;

    // Chat progress
    private boolean announceProgress = false;
    private boolean partyProgressTrackerEnabled = true;

    // Assist / automation (cheat-build gated, see isTriggerBotEnabled/isAutoSolveEnabled/isAutoStartEnabled)
    private boolean triggerBotEnabled = false;
    /** Auto Simon Says as a whole: off, Trigger Bot, Auto Start, Auto Solve and Auto Restart all stand down
     *  whatever their own switches say. */
    private boolean autoSimonSaysEnabled = false;
    // Trigger Bot reaction delay: from detecting the right button to clicking.
    public static final int MAX_TRIGGER_BOT_DELAY_MS = 500;
    private int triggerBotDelayMs = 0;
    private boolean autoSolveEnabled = false;
    private boolean autoSolveRotate = false;
    // Auto-solve pacing: land the WHOLE device attempt (all rounds) within Target +/- Variance overall (jittered),
    // not per round. The four-round device's reveals alone take about 7.5 s: No Rotate bottoms out near 8.5 s, Rotate
    // near 10 s, and a target under that just clicks as fast as it can.
    public static final int MIN_CLICK_TIMER_TARGET_MS = 8_000;
    public static final int MAX_CLICK_TIMER_TARGET_MS = 11_000;
    private static final int DEFAULT_CLICK_TIMER_TARGET_MS = 9_100;
    /** What the removed fifth round took at the same click pace; a target saved for five rounds (11-13 s) drops by it. */
    private static final int FIFTH_ROUND_MS = 3_700;
    private int clickTimerTargetMs = DEFAULT_CLICK_TIMER_TARGET_MS;
    // More jitter than 250ms would throw the result well off the target.
    public static final int MAX_CLICK_TIMER_VARIANCE_MS = 250;
    private int clickTimerVarianceMs = 100;
    // Alternative pacing: a flat ms between clicks instead of an overall-duration target.
    private boolean autoSolveFixedDelayMode = false;
    private int autoSolveFixedDelayMs = 150;
    // Fixed Delay only: each click waits an extra random 0..this ms.
    public static final int MAX_FIXED_DELAY_RANDOM_MS = 500;
    private int autoSolveFixedDelayRandomMs = 0;
    // Rotate mode only. Stim: between rounds the aim retraces the whole round it just finished, first button to last,
    // look only (never clicks), and ends back on the round's first button. An old file's "autoSolveStimButtons" is ignored.
    private boolean autoSolveStim = false;
    // Momentum, 0 = off, up to 100. On, a click goes out once the crosshair is on the button face rather than fully
    // settled, the camera carries part of its speed into the next turn, and it starts toward the next button at the click.
    public static final int MAX_MOMENTUM = 100;
    private int autoSolveMomentum = 0;

    private boolean autoStartEnabled = false;
    // Defaults match a real skip: 3 clicks on the start button about 3 ticks apart; one shared 0-20 slider range.
    private int autoStartClicks = 3;
    private int autoStartClickDelayTicks = 3;
    // Auto Start's click mode follows Auto Solve's Mode: Rotate turns to the start button and clicks once the
    // crosshair is on it (look only), No Rotate is aura (SimonSaysFeature#tickAutoStart). The old
    // "autoStartLookOnlyMode" key is ignored on load and dropped on the next save.

    // Reset / announce
    // The key only sends the announce/reset chat line on demand (tracking restarts by itself on a device reset).
    // The JSON name stays "resetKeyCode" so an existing keybind carries over.
    private int announceKeyCode = -1;
    // Auto and manual restart, both cheat-only (they click the start button).
    private boolean autoRestartEnabled = false;
    private int restartKeyCode = -1;
    private boolean autoSendResetMessage = false;
    private String resetMessageText = "Resetting Simon Says";

    // Gates a few targeted LOGGER.info calls in SimonSaysFeature. No UI toggle; flip it in the config file.
    private boolean diagnosticLoggingEnabled = false;

    private SimonSaysConfig() {
    }

    public static SimonSaysConfig getInstance() {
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
    public boolean isEnabledRaw() { return enabled; }

    /** The stored switch alone (no Skyblock Only gate): a FeatureBits gate. */
    public boolean isSolverEnabledRaw() { return solverEnabled; }

    private static void load0() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new SimonSaysConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            SimonSaysConfig cfg = new SimonSaysConfig();
            cfg.enabled = getBool(obj, "enabled", false);
            cfg.solverEnabled = getBool(obj, "solverEnabled", true);
            cfg.style = getEnum(obj, "style", Style.class, Style.FILLED_OUTLINE);
            cfg.numberOverlay = getBool(obj, "numberOverlay", true);
            cfg.numberScale = obj.has("numberScale") ? obj.get("numberScale").getAsFloat() : 1.0f;
            cfg.firstColor = getInt(obj, "firstColor", 0xFF55FF55);
            cfg.secondColor = getInt(obj, "secondColor", 0xFFFFAA00);
            cfg.thirdColor = getInt(obj, "thirdColor", 0xFFFF5555);
            cfg.preventMisclicksEnabled = getBool(obj, "preventMisclicksEnabled", false);
            cfg.announceProgress = getBool(obj, "announceProgress", false);
            cfg.partyProgressTrackerEnabled = getBool(obj, "partyProgressTrackerEnabled", true);
            cfg.triggerBotEnabled = getBool(obj, "triggerBotEnabled", false);
            cfg.autoSimonSaysEnabled = getBool(obj, "autoSimonSaysEnabled", false);
            cfg.setTriggerBotDelayMs(getInt(obj, "triggerBotDelayMs", 0));
            cfg.autoSolveEnabled = getBool(obj, "autoSolveEnabled", false);
            cfg.autoSolveRotate = getBool(obj, "autoSolveRotate", false);
            // "clickTimerTargetMs" is the five-round key, read only until the new one has been saved.
            cfg.setClickTimerTargetMs(obj.has("timerTargetMs") ? getInt(obj, "timerTargetMs", DEFAULT_CLICK_TIMER_TARGET_MS)
                    : obj.has("clickTimerTargetMs")
                    ? Math.max(11_000, Math.min(13_000, getInt(obj, "clickTimerTargetMs", 12_800))) - FIFTH_ROUND_MS
                    : DEFAULT_CLICK_TIMER_TARGET_MS);
            cfg.setClickTimerVarianceMs(getInt(obj, "clickTimerVarianceMs", 100));
            cfg.autoSolveFixedDelayMode = getBool(obj, "autoSolveFixedDelayMode", false);
            cfg.autoSolveFixedDelayMs = getInt(obj, "autoSolveFixedDelayMs", 150);
            cfg.setAutoSolveFixedDelayRandomMs(getInt(obj, "autoSolveFixedDelayRandomMs", 0));
            cfg.autoSolveStim = getBool(obj, "autoSolveStim", false);
            cfg.setAutoSolveMomentum(getInt(obj, "autoSolveMomentum", 0));
            cfg.autoStartEnabled = getBool(obj, "autoStartEnabled", false);
            cfg.autoStartClicks = getInt(obj, "autoStartClicks", 3);
            // Through the setter's clamp, so an old saved 0 lands in the 1-20 range.
            cfg.setAutoStartClickDelayTicks(getInt(obj, "autoStartClickDelayTicks", 3));
            cfg.announceKeyCode = com.killer560.hub.util.KeyUtil.sanitize(getInt(obj, "resetKeyCode", -1));
            cfg.autoRestartEnabled = getBool(obj, "autoRestartEnabled", false);
            cfg.restartKeyCode = com.killer560.hub.util.KeyUtil.sanitize(getInt(obj, "restartKeyCode", -1));
            cfg.autoSendResetMessage = getBool(obj, "autoSendResetMessage", false);
            cfg.resetMessageText = obj.has("resetMessageText") ? obj.get("resetMessageText").getAsString() : "Resetting Simon Says";
            cfg.diagnosticLoggingEnabled = getBool(obj, "diagnosticLoggingEnabled", false);
            instance = cfg;
        } catch (Exception e) {
            instance = new SimonSaysConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("solverEnabled", solverEnabled);
        obj.addProperty("style", style.name());
        obj.addProperty("numberOverlay", numberOverlay);
        obj.addProperty("numberScale", numberScale);
        obj.addProperty("firstColor", firstColor);
        obj.addProperty("secondColor", secondColor);
        obj.addProperty("thirdColor", thirdColor);
        obj.addProperty("preventMisclicksEnabled", preventMisclicksEnabled);
        obj.addProperty("announceProgress", announceProgress);
        obj.addProperty("partyProgressTrackerEnabled", partyProgressTrackerEnabled);
        obj.addProperty("triggerBotEnabled", triggerBotEnabled);
        obj.addProperty("autoSimonSaysEnabled", autoSimonSaysEnabled);
        obj.addProperty("triggerBotDelayMs", triggerBotDelayMs);
        obj.addProperty("autoSolveEnabled", autoSolveEnabled);
        obj.addProperty("autoSolveRotate", autoSolveRotate);
        obj.addProperty("timerTargetMs", clickTimerTargetMs);
        obj.addProperty("clickTimerVarianceMs", clickTimerVarianceMs);
        obj.addProperty("autoSolveFixedDelayMode", autoSolveFixedDelayMode);
        obj.addProperty("autoSolveFixedDelayMs", autoSolveFixedDelayMs);
        obj.addProperty("autoSolveFixedDelayRandomMs", autoSolveFixedDelayRandomMs);
        obj.addProperty("autoSolveStim", autoSolveStim);
        obj.addProperty("autoSolveMomentum", autoSolveMomentum);
        obj.addProperty("autoStartEnabled", autoStartEnabled);
        obj.addProperty("autoStartClicks", autoStartClicks);
        obj.addProperty("autoStartClickDelayTicks", autoStartClickDelayTicks);
        obj.addProperty("resetKeyCode", announceKeyCode);
        obj.addProperty("autoRestartEnabled", autoRestartEnabled);
        obj.addProperty("restartKeyCode", restartKeyCode);
        obj.addProperty("autoSendResetMessage", autoSendResetMessage);
        obj.addProperty("resetMessageText", resetMessageText);
        obj.addProperty("diagnosticLoggingEnabled", diagnosticLoggingEnabled);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    private static boolean getBool(JsonObject obj, String key, boolean def) {
        return obj.has(key) ? obj.get(key).getAsBoolean() : def;
    }

    private static int getInt(JsonObject obj, String key, int def) { return obj.has(key) ? obj.get(key).getAsInt() : def; }

    private static <E extends Enum<E>> E getEnum(JsonObject obj, String key, Class<E> type, E def) {
        if (!obj.has(key)) return def;
        try {
            return Enum.valueOf(type, obj.get(key).getAsString());
        } catch (Exception e) {
            return def;
        }
    }

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    /** The device tracking and the cheat automation run while Simon Says is on OR an Auto Simon Says feature is: Auto SS reads the
     *  sequence itself, whatever the solver, highlights and party tracker switches say. */
    public boolean isMachineryRaw() {
        return enabled || com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoSimonSaysEnabled
                && (triggerBotEnabled || autoSolveEnabled || autoStartEnabled);
    }

    public boolean isMachineryOn() {
        return isMachineryRaw() && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled; com.killer560.hub.util.FeatureBits.changed();
    }

    public boolean isSolverEnabled() { return solverEnabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setSolverEnabled(boolean solverEnabled) {
        this.solverEnabled = solverEnabled; com.killer560.hub.util.FeatureBits.changed();
    }

    public Style getStyle() { return style; }

    public void setStyle(Style style) { this.style = style; }

    public boolean isNumberOverlay() { return numberOverlay; }

    public void setNumberOverlay(boolean numberOverlay) { this.numberOverlay = numberOverlay; }

    public float getNumberScale() { return numberScale; }

    public void setNumberScale(float numberScale) { this.numberScale = Math.max(0.25f, Math.min(3.0f, numberScale)); }

    public int getFirstColor() { return firstColor; }

    public void setFirstColor(int firstColor) { this.firstColor = firstColor; }

    public int getSecondColor() { return secondColor; }

    public void setSecondColor(int secondColor) { this.secondColor = secondColor; }

    public int getThirdColor() { return thirdColor; }

    public void setThirdColor(int thirdColor) { this.thirdColor = thirdColor; }

    public boolean isPreventMisclicksEnabled() { return preventMisclicksEnabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setPreventMisclicksEnabled(boolean preventMisclicksEnabled) {
        this.preventMisclicksEnabled = preventMisclicksEnabled;
    }

    public boolean isAnnounceProgress() { return announceProgress && com.killer560.hub.util.SkyblockGate.allows(); }

    public void setAnnounceProgress(boolean announceProgress) { this.announceProgress = announceProgress; }

    public boolean isPartyProgressTrackerEnabled() {
        return partyProgressTrackerEnabled && enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setPartyProgressTrackerEnabled(boolean partyProgressTrackerEnabled) {
        this.partyProgressTrackerEnabled = partyProgressTrackerEnabled;
    }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} - a real click-assist
     *  macro, same pattern as Auto Terminals. */
    public boolean isAutoSimonSaysEnabled() { return autoSimonSaysEnabled; }

    public void setAutoSimonSaysEnabled(boolean v) { this.autoSimonSaysEnabled = v; com.killer560.hub.util.FeatureBits.changed(); }

    public boolean isTriggerBotEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoSimonSaysEnabled && triggerBotEnabled
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    public int getTriggerBotDelayMs() { return triggerBotDelayMs; }

    public void setTriggerBotDelayMs(int ms) { this.triggerBotDelayMs = Math.max(0, Math.min(MAX_TRIGGER_BOT_DELAY_MS, ms)); }

    public void setTriggerBotEnabled(boolean triggerBotEnabled) { this.triggerBotEnabled = triggerBotEnabled; com.killer560.hub.util.FeatureBits.changed(); }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} - full no-rotate
     *  auto-clicking through the whole sequence, a real macro. */
    public boolean isAutoSolveEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoSimonSaysEnabled && autoSolveEnabled
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setAutoSolveEnabled(boolean autoSolveEnabled) { this.autoSolveEnabled = autoSolveEnabled; com.killer560.hub.util.FeatureBits.changed(); }

    public boolean isAutoSolveRotate() { return autoSolveRotate; }

    public void setAutoSolveRotate(boolean autoSolveRotate) { this.autoSolveRotate = autoSolveRotate; }

    public int getClickTimerTargetMs() { return clickTimerTargetMs; }

    public void setClickTimerTargetMs(int clickTimerTargetMs) {
        this.clickTimerTargetMs = Math.max(MIN_CLICK_TIMER_TARGET_MS, Math.min(MAX_CLICK_TIMER_TARGET_MS, clickTimerTargetMs));
    }

    public int getClickTimerVarianceMs() { return clickTimerVarianceMs; }

    public void setClickTimerVarianceMs(int clickTimerVarianceMs) {
        this.clickTimerVarianceMs = Math.max(0, Math.min(MAX_CLICK_TIMER_VARIANCE_MS, clickTimerVarianceMs));
    }

    public boolean isAutoSolveFixedDelayMode() { return autoSolveFixedDelayMode; }

    public void setAutoSolveFixedDelayMode(boolean autoSolveFixedDelayMode) {
        this.autoSolveFixedDelayMode = autoSolveFixedDelayMode;
    }

    public int getAutoSolveFixedDelayMs() { return autoSolveFixedDelayMs; }

    public int getAutoSolveFixedDelayRandomMs() { return autoSolveFixedDelayRandomMs; }

    public void setAutoSolveFixedDelayRandomMs(int ms) {
        this.autoSolveFixedDelayRandomMs = Math.max(0, Math.min(MAX_FIXED_DELAY_RANDOM_MS, ms));
    }

    public void setAutoSolveFixedDelayMs(int autoSolveFixedDelayMs) {
        this.autoSolveFixedDelayMs = Math.max(0, Math.min(3000, autoSolveFixedDelayMs));
    }

    /** Stim (Rotate mode): the stored switch. Cheat-gated, since it only ever moves an automated aim. */
    public boolean isAutoSolveStim() { return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoSolveStim; }

    public void setAutoSolveStim(boolean autoSolveStim) { this.autoSolveStim = autoSolveStim; }

    /** Momentum (Rotate mode), 0-100; 0 is off. Always 0 on the legit build. */
    public int getAutoSolveMomentum() { return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED ? autoSolveMomentum : 0; }

    public void setAutoSolveMomentum(int momentum) { this.autoSolveMomentum = Math.max(0, Math.min(MAX_MOMENTUM, momentum)); }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} - auto-clicking the start
     *  button to set up a "skip". SimonSaysFeature fires it when the Goldor phase-start line is seen. */
    public boolean isAutoStartEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoSimonSaysEnabled && autoStartEnabled
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setAutoStartEnabled(boolean autoStartEnabled) { this.autoStartEnabled = autoStartEnabled; com.killer560.hub.util.FeatureBits.changed(); }

    public int getAutoStartClicks() { return autoStartClicks; }

    public void setAutoStartClicks(int autoStartClicks) { this.autoStartClicks = Math.max(0, Math.min(20, autoStartClicks)); }

    public int getAutoStartClickDelayTicks() { return autoStartClickDelayTicks; }

    public void setAutoStartClickDelayTicks(int autoStartClickDelayTicks) {
        // Min 1: 0 ticks would fire every click on the same tick.
        this.autoStartClickDelayTicks = Math.max(1, Math.min(20, autoStartClickDelayTicks));
    }

    /** Gated on {@link com.killer560.hub.BuildVariant#CHEAT_FEATURES_ENABLED} - clicks the start button. */
    public boolean isAutoRestartEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoSimonSaysEnabled && autoRestartEnabled
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean getAutoRestartRaw() { return autoRestartEnabled; }

    public void setAutoRestartEnabled(boolean autoRestartEnabled) { this.autoRestartEnabled = autoRestartEnabled; }

    /** -1 when unset, on the legit build (cheat-gated like the other start-button clicks), or with Auto Simon Says switched
     *  off as a whole: the key clicks the start button, so it stands down with the rest. */
    public int getRestartKeyCode() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && autoSimonSaysEnabled ? restartKeyCode : -1;
    }

    public void setRestartKeyCode(int restartKeyCode) { this.restartKeyCode = restartKeyCode; }

    public int getAnnounceKeyCode() { return announceKeyCode; }

    public void setAnnounceKeyCode(int announceKeyCode) { this.announceKeyCode = announceKeyCode; }

    public boolean isAutoSendResetMessage() { return autoSendResetMessage; }

    public void setAutoSendResetMessage(boolean autoSendResetMessage) { this.autoSendResetMessage = autoSendResetMessage; }

    public String getResetMessageText() { return resetMessageText; }

    public void setResetMessageText(String resetMessageText) { this.resetMessageText = resetMessageText; }

    public boolean isDiagnosticLoggingEnabled() { return diagnosticLoggingEnabled; }
    public void setDiagnosticLoggingEnabled(boolean v) { diagnosticLoggingEnabled = v; }

}
