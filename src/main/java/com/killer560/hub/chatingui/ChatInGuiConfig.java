package com.killer560.hub.chatingui;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Chat In Menus settings (see {@link ChatInGuiFeature}); off by default. */
public final class ChatInGuiConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-chatingui.json");

    private static ChatInGuiConfig instance;

    private boolean enabled = false;
    /** A GLFW key or a {@link KeyUtil} mouse code; {@link KeyUtil#NONE} follows the game's own Chat key. */
    private int keyCode = KeyUtil.NONE;

    private ChatInGuiConfig() {
    }

    public static ChatInGuiConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        ChatInGuiConfig cfg = new ChatInGuiConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.keyCode = KeyUtil.sanitizeBind(ConfigJson.getInt(obj, "keyCode", KeyUtil.NONE));
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("keyCode", keyCode);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getKeyCode() {
        return keyCode;
    }

    public void setKeyCode(int keyCode) {
        this.keyCode = keyCode;
    }
}
