package com.killer560.hub.secrettrigger;

import com.killer560.hub.secrets.SecretTypes;
import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;

/** Persisted "Secret Triggerbot" settings, see {@link SecretTriggerbotFeature}. Cheat build only. */
public final class SecretTriggerbotConfig {

    public static final int MAX_DELAY_MS = 1000;
    public static final int MAX_COOLDOWN_MS = 1000;

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-secrettriggerbot.json");

    private static SecretTriggerbotConfig instance;

    private boolean enabled = false;
    private int delayMs = 0;
    private int cooldownMs = 250;
    private boolean swapEnabled = false;
    private int swapSlot = 1;
    private boolean swapBack = false;
    /** Boss levers are off by default: it stood down in boss before the choice existed. */
    public final SecretTypes types = new SecretTypes(false);

    private SecretTriggerbotConfig() {
    }

    public static SecretTriggerbotConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        SecretTriggerbotConfig cfg = new SecretTriggerbotConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", cfg.enabled);
            cfg.setDelayMs(ConfigJson.getInt(obj, "delayMs", cfg.delayMs));
            cfg.setCooldownMs(ConfigJson.getInt(obj, "cooldownMs", cfg.cooldownMs));
            cfg.swapEnabled = ConfigJson.getBool(obj, "swapEnabled", cfg.swapEnabled);
            cfg.setSwapSlot(ConfigJson.getInt(obj, "swapSlot", cfg.swapSlot));
            cfg.swapBack = ConfigJson.getBool(obj, "swapBack", cfg.swapBack);
            cfg.types.load(obj);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("delayMs", delayMs);
        obj.addProperty("cooldownMs", cooldownMs);
        obj.addProperty("swapEnabled", swapEnabled);
        obj.addProperty("swapSlot", swapSlot);
        obj.addProperty("swapBack", swapBack);
        types.save(obj);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Hard-gated: the legit jar can never report true, even from a copied cheat-build config. */
    public boolean isEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public int getDelayMs() { return delayMs; }

    public void setDelayMs(int ms) { this.delayMs = Math.max(0, Math.min(MAX_DELAY_MS, ms)); }

    public int getCooldownMs() { return cooldownMs; }

    public void setCooldownMs(int ms) { this.cooldownMs = Math.max(0, Math.min(MAX_COOLDOWN_MS, ms)); }

    public boolean isSwapEnabled() { return swapEnabled; }

    public void setSwapEnabled(boolean swapEnabled) { this.swapEnabled = swapEnabled; }

    /** 1-9 (hotbar slot number as shown to the player). */
    public int getSwapSlot() { return swapSlot; }

    public void setSwapSlot(int slot) { this.swapSlot = Math.max(1, Math.min(9, slot)); }

    public boolean isSwapBack() { return swapBack; }

    public void setSwapBack(boolean swapBack) { this.swapBack = swapBack; }
}
