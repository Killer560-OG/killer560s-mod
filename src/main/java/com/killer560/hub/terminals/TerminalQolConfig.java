package com.killer560.hub.terminals;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Terminal QoL settings, see {@link TerminalQolFeature}. A separate file from {@link TerminalSolverConfig}:
 *  none of these touch the solver's highlighting, and they work with the solver on or off. Everything ships OFF. */
public final class TerminalQolConfig {

    /** The Protection threshold slider bounds. */
    public static final int MIN_PROTECTION_MS = 100;
    public static final int MAX_PROTECTION_MS = 700;
    public static final int DEFAULT_PROTECTION_MS = 400;

    /** 0 = auto: leave Minecraft's own GUI scale alone. */
    public static final int MIN_GUI_SCALE = 0;
    public static final int MAX_GUI_SCALE = 5;

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-terminalqol.json");

    private static TerminalQolConfig instance;

    private boolean protectionEnabled = false;
    private int protectionThresholdMs = DEFAULT_PROTECTION_MS;
    /** The effective threshold is the slider minus the ping, so the player need not re-tune it. */
    private boolean protectionSubtractPing = true;

    private boolean dropKeyEnabled = false;
    /** GLFW key code the vanilla Drop key is re-bound to while a terminal is open; -1 = unbound, so nothing drops. */
    private int dropKeyCode = -1;
    /** Crash recovery, see {@link TerminalQolFeature#restoreDropKeyAfterCrash()}: non-empty only while the Drop key is swapped out. */
    private String savedDropKeyName = "";

    private boolean melodyKeysEnabled = false;

    private int terminalGuiScale = 0;
    private int melodyGuiScale = 0;

    /** Terminal Sounds: a sound (clicksound/ClickSounds id) per correct click and per finished terminal; "default" adds none. Volume is a percent. */
    private boolean terminalSounds = false;
    private String clickSound = "tick";
    private String completeSound = "chime";
    private int soundVolume = 100;
    /** Terminal Click Path (the Terminal Click): your clicks drawn as dots and lines for 4 s after the terminal closes. */
    private boolean clickPath = false;

    private boolean hideCompletionTitles = false;
    private boolean hideCompletionChat = false;
    /** Your own "activated a terminal! (n/m)" still shows, everyone else's is hidden. */
    private boolean hideCompletionOnlyOthers = true;

    private TerminalQolConfig() {
    }

    public static TerminalQolConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new TerminalQolConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            TerminalQolConfig cfg = new TerminalQolConfig();
            cfg.protectionEnabled = ConfigJson.getBool(obj, "protectionEnabled", false);
            cfg.protectionThresholdMs = clampThreshold(ConfigJson.getInt(obj, "protectionThresholdMs", DEFAULT_PROTECTION_MS));
            cfg.protectionSubtractPing = ConfigJson.getBool(obj, "protectionSubtractPing", true);
            cfg.dropKeyEnabled = ConfigJson.getBool(obj, "dropKeyEnabled", false);
            cfg.dropKeyCode = ConfigJson.getInt(obj, "dropKeyCode", -1);
            cfg.savedDropKeyName = ConfigJson.getString(obj, "savedDropKeyName", "");
            cfg.melodyKeysEnabled = ConfigJson.getBool(obj, "melodyKeysEnabled", false);
            cfg.terminalGuiScale = clampGuiScale(ConfigJson.getInt(obj, "terminalGuiScale", 0));
            cfg.melodyGuiScale = clampGuiScale(ConfigJson.getInt(obj, "melodyGuiScale", 0));
            cfg.terminalSounds = ConfigJson.getBool(obj, "terminalSounds", false);
            cfg.clickSound = ConfigJson.getString(obj, "clickSound", "tick");
            cfg.completeSound = ConfigJson.getString(obj, "completeSound", "chime");
            cfg.soundVolume = Math.max(0, Math.min(100, ConfigJson.getInt(obj, "soundVolume", 100)));
            cfg.clickPath = ConfigJson.getBool(obj, "clickPath", false);
            cfg.hideCompletionTitles = ConfigJson.getBool(obj, "hideCompletionTitles", false);
            cfg.hideCompletionChat = ConfigJson.getBool(obj, "hideCompletionChat", false);
            cfg.hideCompletionOnlyOthers = ConfigJson.getBool(obj, "hideCompletionOnlyOthers", true);
            instance = cfg;
        } catch (Exception e) {
            instance = new TerminalQolConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("protectionEnabled", protectionEnabled);
        obj.addProperty("protectionThresholdMs", protectionThresholdMs);
        obj.addProperty("protectionSubtractPing", protectionSubtractPing);
        obj.addProperty("dropKeyEnabled", dropKeyEnabled);
        obj.addProperty("dropKeyCode", dropKeyCode);
        obj.addProperty("savedDropKeyName", savedDropKeyName);
        obj.addProperty("melodyKeysEnabled", melodyKeysEnabled);
        obj.addProperty("terminalGuiScale", terminalGuiScale);
        obj.addProperty("melodyGuiScale", melodyGuiScale);
        obj.addProperty("terminalSounds", terminalSounds);
        obj.addProperty("clickSound", clickSound);
        obj.addProperty("completeSound", completeSound);
        obj.addProperty("soundVolume", soundVolume);
        obj.addProperty("clickPath", clickPath);
        obj.addProperty("hideCompletionTitles", hideCompletionTitles);
        obj.addProperty("hideCompletionChat", hideCompletionChat);
        obj.addProperty("hideCompletionOnlyOthers", hideCompletionOnlyOthers);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    private static int clampThreshold(int value) { return Math.max(MIN_PROTECTION_MS, Math.min(MAX_PROTECTION_MS, value)); }

    private static int clampGuiScale(int value) { return Math.max(MIN_GUI_SCALE, Math.min(MAX_GUI_SCALE, value)); }


    public boolean isProtectionEnabled() { return protectionEnabled && com.killer560.hub.util.SkyblockGate.allows(); }

    /** Raw saved value, ignoring the Skyblock gate - for the settings GUI's own button label. */
    public boolean isProtectionEnabledRaw() { return protectionEnabled; }

    public void setProtectionEnabled(boolean protectionEnabled) { this.protectionEnabled = protectionEnabled; }

    public int getProtectionThresholdMs() { return protectionThresholdMs; }

    public void setProtectionThresholdMs(int protectionThresholdMs) {
        this.protectionThresholdMs = clampThreshold(protectionThresholdMs);
    }

    public boolean isProtectionSubtractPing() { return protectionSubtractPing; }

    public void setProtectionSubtractPing(boolean protectionSubtractPing) {
        this.protectionSubtractPing = protectionSubtractPing;
    }


    public boolean isDropKeyEnabled() { return dropKeyEnabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public boolean isDropKeyEnabledRaw() { return dropKeyEnabled; }

    public void setDropKeyEnabled(boolean dropKeyEnabled) { this.dropKeyEnabled = dropKeyEnabled; }

    public int getDropKeyCode() { return dropKeyCode; }

    public void setDropKeyCode(int dropKeyCode) { this.dropKeyCode = dropKeyCode; }

    public String getSavedDropKeyName() { return savedDropKeyName == null ? "" : savedDropKeyName; }

    public void setSavedDropKeyName(String savedDropKeyName) {
        this.savedDropKeyName = savedDropKeyName == null ? "" : savedDropKeyName;
    }


    public boolean isMelodyKeysEnabled() { return melodyKeysEnabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public boolean isMelodyKeysEnabledRaw() { return melodyKeysEnabled; }

    public void setMelodyKeysEnabled(boolean melodyKeysEnabled) { this.melodyKeysEnabled = melodyKeysEnabled; }


    /** @return 0 when the scale override is off, or when the Skyblock gate says we aren't on Skyblock/p3sim. */
    public int getTerminalGuiScale() { return com.killer560.hub.util.SkyblockGate.allows() ? terminalGuiScale : 0; }

    public int getTerminalGuiScaleRaw() { return terminalGuiScale; }

    public void setTerminalGuiScale(int terminalGuiScale) { this.terminalGuiScale = clampGuiScale(terminalGuiScale); }

    public int getMelodyGuiScale() { return com.killer560.hub.util.SkyblockGate.allows() ? melodyGuiScale : 0; }

    public int getMelodyGuiScaleRaw() { return melodyGuiScale; }

    public void setMelodyGuiScale(int melodyGuiScale) { this.melodyGuiScale = clampGuiScale(melodyGuiScale); }


    public boolean isTerminalSounds() { return terminalSounds && com.killer560.hub.util.SkyblockGate.allows(); }

    public boolean isTerminalSoundsRaw() { return terminalSounds; }

    public void setTerminalSounds(boolean terminalSounds) { this.terminalSounds = terminalSounds; }

    public String getClickSound() { return clickSound; }

    public void setClickSound(String clickSound) { this.clickSound = clickSound; }

    public String getCompleteSound() { return completeSound; }

    public void setCompleteSound(String completeSound) { this.completeSound = completeSound; }

    public int getSoundVolume() { return soundVolume; }

    public void setSoundVolume(int soundVolume) { this.soundVolume = Math.max(0, Math.min(100, soundVolume)); }

    public boolean isClickPath() { return clickPath && com.killer560.hub.util.SkyblockGate.allows(); }

    public boolean isClickPathRaw() { return clickPath; }

    public void setClickPath(boolean clickPath) { this.clickPath = clickPath; }

    public boolean isHideCompletionTitles() { return hideCompletionTitles && com.killer560.hub.util.SkyblockGate.allows(); }

    public boolean isHideCompletionTitlesRaw() { return hideCompletionTitles; }

    public void setHideCompletionTitles(boolean hideCompletionTitles) { this.hideCompletionTitles = hideCompletionTitles; }

    public boolean isHideCompletionChat() { return hideCompletionChat && com.killer560.hub.util.SkyblockGate.allows(); }

    public boolean isHideCompletionChatRaw() { return hideCompletionChat; }

    public void setHideCompletionChat(boolean hideCompletionChat) { this.hideCompletionChat = hideCompletionChat; }

    public boolean isHideCompletionOnlyOthers() { return hideCompletionOnlyOthers; }

    public void setHideCompletionOnlyOthers(boolean hideCompletionOnlyOthers) {
        this.hideCompletionOnlyOthers = hideCompletionOnlyOthers;
    }
}
