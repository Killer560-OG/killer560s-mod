package com.killer560.hub.melody;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.killer560.hub.partydata.PartyDataConfig;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;

/**
 * Persisted Team Melody settings - see {@link MelodyTrackerFeature}. Two independent switches, both default OFF:
 * {@link #isHudEnabled()} (the HUD element) and {@link #isShareProgress()} (whether OUR tracker's progress is
 * published to the relay and/or the reference). The read-only tracker itself always runs.
 */
public final class MelodyHudConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-teammelody.json");

    private static volatile MelodyHudConfig instance;
    /** Testkit: the thread that last read the file. */
    public static volatile String loadThreadForTest;

    private boolean hudEnabled = false;
    private boolean shareProgress;

    private MelodyHudConfig() {
    }

    /**
     * The settings. The file is read once, off the render thread (started at client start by {@link #loadInBackground()});
     * until that read lands, the render thread gets plain defaults and no disk (HUD and tick code call this every tick).
     * Any other thread loads it itself.
     */
    public static MelodyHudConfig getInstance() {
        MelodyHudConfig c = instance;
        if (c != null) {
            return c;
        }
        if (net.minecraft.client.Minecraft.getInstance().isSameThread()) {
            return new MelodyHudConfig();
        }
        return ensureLoaded();
    }

    /** Reads the file now when nothing has yet (only a caller that must not see defaults, off the frame path). */
    public static synchronized MelodyHudConfig ensureLoaded() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void loadInBackground() {
        Thread t = new Thread(MelodyHudConfig::ensureLoaded, "killer560smod-melody-config");
        t.setDaemon(true);
        t.start();
    }

    public static void load() {
        loadThreadForTest = Thread.currentThread().getName();
        // Sharing is OFF by default, independent of any other setting.
        MelodyHudConfig cfg = new MelodyHudConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.hudEnabled = ConfigJson.getBool(obj, "hudEnabled", false);
            cfg.shareProgress = ConfigJson.getBool(obj, "shareProgress", false);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("hudEnabled", hudEnabled);
        obj.addProperty("shareProgress", shareProgress);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isHudEnabled() { return hudEnabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public boolean isHudEnabledRaw() { return hudEnabled; }

    public void setHudEnabled(boolean hudEnabled) { this.hudEnabled = hudEnabled; }

    /** Publish OUR own read-only tracker's progress (relay + the reference, when its own toggle/connection allow it).
     *  Never affects what we RECEIVE from teammates - that's always shown once known. */
    public boolean isShareProgress() { return shareProgress; }

    public void setShareProgress(boolean shareProgress) { this.shareProgress = shareProgress; }
}
