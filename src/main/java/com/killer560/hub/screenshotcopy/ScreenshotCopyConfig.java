package com.killer560.hub.screenshotcopy;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Screenshots settings (Auto Copy Screenshots and Screenshot Editor, two independent switches) - see {@link ScreenshotCopyFeature}. */
public final class ScreenshotCopyConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-screenshotcopy.json");

    private static ScreenshotCopyConfig instance;

    /** Auto Copy Screenshots (the old "enabled" key). */
    private boolean enabled = false;
    /** Screenshot Editor (smalllist-1202). A file from before has no "editor" key: it takes the saved copy value, so nobody loses the editor. */
    private boolean editor = false;

    private ScreenshotCopyConfig() {
    }

    public static ScreenshotCopyConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new ScreenshotCopyConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            ScreenshotCopyConfig cfg = new ScreenshotCopyConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.editor = ConfigJson.getBool(obj, "editor", cfg.enabled);
            instance = cfg;
        } catch (Exception e) {
            instance = new ScreenshotCopyConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("editor", editor);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled; }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isEditorEnabled() { return editor; }

    public void setEditorEnabled(boolean editor) { this.editor = editor; }
}
