package com.killer560.hub.luck;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * How Lucky Are You settings ({@code config/killer560/skyblock/luck/killer560smod-luck.json}). The records themselves
 * (attempts, expected, drops) are in the shared store ({@link LuckStore}), not here.
 */
public final class LuckConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-luck.json");

    /** Magic Find for a slayer kill: the last value Hypixel printed on a drop line, or the one typed here. */
    public enum MagicFindMode {
        AUTO("Last Seen"), MANUAL("Manual");

        public final String label;

        MagicFindMode(String label) {
            this.label = label;
        }
    }

    public static final int MAX_MAGIC_FIND = 500;

    private static LuckConfig instance;

    private boolean enabled = true;
    private boolean announce = false;
    private MagicFindMode magicFindMode = MagicFindMode.AUTO;
    private int manualMagicFind = 0;
    /** An old "Chest Odds: S+ Max Bonuses" choice, kept: it assumed every chest bonus. */
    private boolean assumeAllBonuses;
    /** Sends a summary of your luck to the mod users in your relay room. Off until he turns it on (opt-in). */
    private boolean shareMyLuck = false;

    private LuckConfig() {
    }

    public static LuckConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        LuckConfig cfg = new LuckConfig();
        if (Files.exists(CONFIG_PATH)) {
            try {
                JsonObject o = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
                cfg.enabled = ConfigJson.getBool(o, "enabled", true);
                // Version 2: the drop line's old default was on, so a file from before it starts off.
                cfg.announce = ConfigJson.getInt(o, "version", 1) >= 2 && ConfigJson.getBool(o, "announce", false);
                cfg.assumeAllBonuses = "MAX".equals(ConfigJson.getString(o, "chestOdds", null))
                        || ConfigJson.getBool(o, "assumeAllBonuses", false);
                cfg.magicFindMode = ConfigJson.getEnum(o, "magicFindMode", MagicFindMode.class, MagicFindMode.AUTO);
                cfg.manualMagicFind = clampMf(ConfigJson.getInt(o, "manualMagicFind", 0));
                cfg.shareMyLuck = ConfigJson.getBool(o, "shareMyLuck", false);
            } catch (Exception e) {
                ConfigJson.backupBroken(CONFIG_PATH);
            }
        }
        instance = cfg;
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.addProperty("version", 2);
        o.addProperty("announce", announce);
        o.addProperty("assumeAllBonuses", assumeAllBonuses);
        o.addProperty("magicFindMode", magicFindMode.name());
        o.addProperty("manualMagicFind", manualMagicFind);
        o.addProperty("shareMyLuck", shareMyLuck);
        ConfigJson.write(CONFIG_PATH, o);
    }

    private static int clampMf(int v) {
        return Math.max(0, Math.min(MAX_MAGIC_FIND, v));
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean v) {
        enabled = v;
    }

    public boolean isAnnounce() {
        return announce;
    }

    public void setAnnounce(boolean v) {
        announce = v;
    }

    public int treasure(String profile) {
        int seen = Math.clamp(LuckStore.bonus(profile, LuckStore.TREASURE), 0, 3);
        return seen == 0 && assumeAllBonuses ? 3 : seen;
    }

    public int bossLuck(String profile) {
        int seen = Math.clamp(LuckStore.bonus(profile, LuckStore.BOSS_LUCK), 0, 4);
        return seen == 0 && assumeAllBonuses ? 4 : seen;
    }

    boolean isAssumeAllBonuses() {
        return assumeAllBonuses;
    }

    public MagicFindMode getMagicFindMode() {
        return magicFindMode;
    }

    public void setMagicFindMode(MagicFindMode v) {
        magicFindMode = v == null ? MagicFindMode.AUTO : v;
    }

    public int getManualMagicFind() {
        return manualMagicFind;
    }

    public void setManualMagicFind(int v) {
        manualMagicFind = clampMf(v);
    }

    public boolean isShareMyLuck() {
        return shareMyLuck;
    }

    public void setShareMyLuck(boolean v) {
        shareMyLuck = v;
    }

}
