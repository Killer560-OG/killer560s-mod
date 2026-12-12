package com.killer560.hub.antimacro;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Anti Macro Check settings ({@link AntiMacroCheck}): off by default, each trigger on once the switch is. */
public final class AntiMacroConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-antimacro.json");
    private static AntiMacroConfig instance;

    private boolean enabled = false;
    private boolean teleport = true;
    private boolean camera = true;
    private boolean hotbar = true;
    private boolean message = true;

    private AntiMacroConfig() {
    }

    public static AntiMacroConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        AntiMacroConfig cfg = new AntiMacroConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.teleport = ConfigJson.getBool(obj, "teleport", true);
            cfg.camera = ConfigJson.getBool(obj, "camera", true);
            cfg.hotbar = ConfigJson.getBool(obj, "hotbar", true);
            cfg.message = ConfigJson.getBool(obj, "message", true);
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("teleport", teleport);
        obj.addProperty("camera", camera);
        obj.addProperty("hotbar", hotbar);
        obj.addProperty("message", message);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; }
    public boolean isTeleport() { return teleport; }
    public void setTeleport(boolean v) { teleport = v; }
    public boolean isCamera() { return camera; }
    public void setCamera(boolean v) { camera = v; }
    public boolean isHotbar() { return hotbar; }
    public void setHotbar(boolean v) { hotbar = v; }
    public boolean isMessage() { return message; }
    public void setMessage(boolean v) { message = v; }
}
