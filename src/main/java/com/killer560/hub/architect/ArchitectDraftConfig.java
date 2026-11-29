package com.killer560.hub.architect;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;

/** Architect's First Draft settings - see {@link ArchitectDraftFeature}. Both off by default (new feature). */
public final class ArchitectDraftConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-architectdraft.json");

    private static ArchitectDraftConfig instance;

    /** On a puzzle fail, post a local clickable line that gets a First Draft from your sack. */
    private boolean clickMessage = false;
    /** Cheat build only: when the fail line names YOU, get it from the sack straight away. */
    private boolean autoGet = false;
    /** Cheat build only: after YOUR fail in a room an auto puzzle is on for, use the draft and let the auto solve it again. */
    private boolean autoRestart = false;

    private ArchitectDraftConfig() {
    }

    public static ArchitectDraftConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        ArchitectDraftConfig cfg = new ArchitectDraftConfig();
        JsonObject o = ConfigJson.read(CONFIG_PATH);
        if (o != null) {
            cfg.clickMessage = ConfigJson.getBool(o, "clickMessage", false);
            cfg.autoGet = ConfigJson.getBool(o, "autoGet", false);
            cfg.autoRestart = ConfigJson.getBool(o, "autoRestart", false);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("clickMessage", clickMessage);
        o.addProperty("autoGet", autoGet);
        o.addProperty("autoRestart", autoRestart);
        ConfigJson.write(CONFIG_PATH, o);
    }

    public boolean isClickMessage() {
        return clickMessage && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isClickMessageRaw() {
        return clickMessage;
    }

    public void setClickMessage(boolean v) {
        clickMessage = v;
    }

    public boolean isAutoGet() {
        return autoGet && com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isAutoGetRaw() {
        return autoGet;
    }

    public void setAutoGet(boolean v) {
        autoGet = v;
    }

    public boolean isAutoRestart() {
        return autoRestart && com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isAutoRestartRaw() {
        return autoRestart;
    }

    public void setAutoRestart(boolean v) {
        autoRestart = v;
    }
}
