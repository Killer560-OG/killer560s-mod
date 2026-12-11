package com.killer560.hub.bugreport;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted Bug Report settings; the one setting is whether {@code latest.log} goes into the zip. */
public final class BugReportConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-bugreport.json");

    private static BugReportConfig instance;

    private boolean includeLog = true;
    private boolean recordEvents = true;

    private BugReportConfig() {
    }

    public static BugReportConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new BugReportConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            BugReportConfig cfg = new BugReportConfig();
            cfg.includeLog = ConfigJson.getBool(obj, "includeLog", true);
            cfg.recordEvents = ConfigJson.getBool(obj, "recordEvents", true);
            instance = cfg;
        } catch (Exception e) {
            instance = new BugReportConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("includeLog", includeLog);
        obj.addProperty("recordEvents", recordEvents);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Whether the event recorder ({@link EventLog}) keeps its in-memory history for bug reports (default on; memory only). */
    public boolean isRecordEvents() {
        return recordEvents;
    }

    public void setRecordEvents(boolean on) {
        recordEvents = on;
        EventLog.apply(on);
    }

    public boolean isIncludeLog() {
        return includeLog;
    }

    public void setIncludeLog(boolean includeLog) {
        this.includeLog = includeLog;
    }
}
