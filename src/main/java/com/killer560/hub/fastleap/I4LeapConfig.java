package com.killer560.hub.fastleap;

import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.dungeonclass.DungeonClass;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Persisted I4 Leap settings - see {@link I4LeapFeature}. Cheat-gated getters, everything defaults OFF. Saved to
 *  {@code config/killer560/dungeons/terminals/killer560smod-i4leap.json}. */
public final class I4LeapConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-i4leap.json");

    public enum TargetType {
        CLASS("Class"), PLAYER("Player"), MELODY("Melody");

        public final String label;

        TargetType(String label) {
            this.label = label;
        }
    }

    /** The Melody backup: a class or a player. */
    public enum BackupType {
        CLASS("Class"), PLAYER("Player");

        public final String label;

        BackupType(String label) {
            this.label = label;
        }
    }

    private static I4LeapConfig instance;

    private boolean enabled = false;
    private boolean auto = false;
    private boolean fastLeap = false;
    private boolean preventInputs = false;
    private TargetType targetType = TargetType.CLASS;
    private DungeonClass targetClass = null;
    private String targetName = "";
    private BackupType backupType = BackupType.CLASS;
    private DungeonClass backupClass = null;
    private String backupName = "";

    private I4LeapConfig() {
    }

    public static I4LeapConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        I4LeapConfig cfg = new I4LeapConfig();
        if (Files.exists(CONFIG_PATH)) {
            try {
                JsonObject o = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
                cfg.enabled = ConfigJson.getBool(o, "enabled", false);
                cfg.auto = ConfigJson.getBool(o, "auto", false);
                cfg.fastLeap = ConfigJson.getBool(o, "fastLeap", false);
                cfg.preventInputs = ConfigJson.getBool(o, "preventInputs", false);
                cfg.targetType = ConfigJson.getEnum(o, "targetType", TargetType.class, TargetType.CLASS);
                cfg.targetClass = DungeonClass.byName(ConfigJson.getString(o, "targetClass", ""));
                cfg.targetName = ConfigJson.getString(o, "targetName", "");
                cfg.backupType = ConfigJson.getEnum(o, "backupType", BackupType.class, BackupType.CLASS);
                cfg.backupClass = DungeonClass.byName(ConfigJson.getString(o, "backupClass", ""));
                cfg.backupName = ConfigJson.getString(o, "backupName", "");
            } catch (Exception e) {
                FastLeapFeature.LOGGER.warn("[I4Leap] Failed to read {} - using defaults", CONFIG_PATH, e);
                cfg = new I4LeapConfig();
            }
        }
        instance = cfg;
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.addProperty("auto", auto);
        o.addProperty("fastLeap", fastLeap);
        o.addProperty("preventInputs", preventInputs);
        o.addProperty("targetType", targetType.name());
        o.addProperty("targetClass", targetClass == null ? "" : targetClass.name());
        o.addProperty("targetName", targetName);
        o.addProperty("backupType", backupType.name());
        o.addProperty("backupClass", backupClass == null ? "" : backupClass.name());
        o.addProperty("backupName", backupName);
        ConfigJson.write(CONFIG_PATH, o);
    }

    public boolean isEnabled() {
        return BuildVariant.CHEAT_FEATURES_ENABLED && enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setEnabled(boolean v) {
        enabled = v;
    }

    public boolean isAuto() {
        return BuildVariant.CHEAT_FEATURES_ENABLED && auto;
    }

    public void setAuto(boolean v) {
        auto = v;
    }

    public boolean isFastLeap() {
        return BuildVariant.CHEAT_FEATURES_ENABLED && fastLeap;
    }

    public void setFastLeap(boolean v) {
        fastLeap = v;
    }

    public boolean isPreventInputs() {
        return BuildVariant.CHEAT_FEATURES_ENABLED && preventInputs;
    }

    public void setPreventInputs(boolean v) {
        preventInputs = v;
    }

    public TargetType getTargetType() {
        return targetType;
    }

    public void setTargetType(TargetType v) {
        targetType = v == null ? TargetType.CLASS : v;
    }

    public DungeonClass getTargetClass() {
        return targetClass;
    }

    public void setTargetClass(DungeonClass v) {
        targetClass = v;
    }

    public String getTargetName() {
        return targetName;
    }

    public void setTargetName(String v) {
        targetName = v == null ? "" : v.trim();
    }

    public BackupType getBackupType() {
        return backupType;
    }

    public void setBackupType(BackupType v) {
        backupType = v == null ? BackupType.CLASS : v;
    }

    public DungeonClass getBackupClass() {
        return backupClass;
    }

    public void setBackupClass(DungeonClass v) {
        backupClass = v;
    }

    public String getBackupName() {
        return backupName;
    }

    public void setBackupName(String v) {
        backupName = v == null ? "" : v.trim();
    }
}
