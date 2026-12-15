package com.killer560.hub.luck;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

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
    /** Best chest bonuses read per SkyBlock profile: {Treasure accessory tier, Boss Luck level}. */
    private final Map<String, int[]> bonuses = new HashMap<>();
    /** An old "Chest Odds: S+ Max Bonuses" choice, kept: it assumed every chest bonus. */
    private boolean assumeAllBonuses;
    /** Sends a summary of your luck to the mod users in your relay room. Off until he turns it on (opt-in). */
    private boolean shareMyLuck = false;
    /** Leaves out the mob kills and drops counted before howlucky-1202, when about two kills in three were missed. */
    private boolean hideOldMobs = false;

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
                cfg.assumeAllBonuses = "MAX".equals(o.has("chestOdds") ? o.get("chestOdds").getAsString() : null)
                        || ConfigJson.getBool(o, "assumeAllBonuses", false);
                JsonObject b = ConfigJson.getObject(o, "chestBonuses");
                if (b != null) {
                    for (String profile : b.keySet()) {
                        var two = b.getAsJsonArray(profile);
                        cfg.bonuses.put(profile, new int[]{Math.max(0, Math.min(3, two.get(0).getAsInt())),
                                Math.max(0, Math.min(4, two.get(1).getAsInt()))});
                    }
                }
                cfg.magicFindMode = ConfigJson.getEnum(o, "magicFindMode", MagicFindMode.class, MagicFindMode.AUTO);
                cfg.manualMagicFind = clampMf(ConfigJson.getInt(o, "manualMagicFind", 0));
                cfg.shareMyLuck = ConfigJson.getBool(o, "shareMyLuck", false);
                cfg.hideOldMobs = ConfigJson.getBool(o, "hideOldMobs", false);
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
        JsonObject b = new JsonObject();
        bonuses.forEach((profile, two) -> {
            JsonArray a = new JsonArray();
            a.add(two[0]);
            a.add(two[1]);
            b.add(profile, a);
        });
        o.add("chestBonuses", b);
        o.addProperty("magicFindMode", magicFindMode.name());
        o.addProperty("manualMagicFind", manualMagicFind);
        o.addProperty("shareMyLuck", shareMyLuck);
        o.addProperty("hideOldMobs", hideOldMobs);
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
        int seen = bonuses.getOrDefault(profile, new int[2])[0];
        return seen == 0 && assumeAllBonuses ? 3 : seen;
    }

    public int bossLuck(String profile) {
        int seen = bonuses.getOrDefault(profile, new int[2])[1];
        return seen == 0 && assumeAllBonuses ? 4 : seen;
    }

    /** Changes whenever a bonus does (the screen's rows are cached). */
    String bonusKey() {
        return bonuses.values().stream().mapToInt(a -> a[0] * 8 + a[1]).sum() + "" + assumeAllBonuses;
    }

    /** Keeps the higher of what was stored and what was just read; true when something went up. */
    boolean raiseBonuses(String profile, int treasure, int bossLuck) {
        if (profile == null) {
            return false;
        }
        int[] two = bonuses.getOrDefault(profile, new int[2]);
        if (treasure <= two[0] && bossLuck <= two[1]) {
            return false;
        }
        bonuses.put(profile, new int[]{Math.max(treasure, two[0]), Math.max(bossLuck, two[1])});
        return true;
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

    public boolean isHideOldMobs() {
        return hideOldMobs;
    }

    public void setHideOldMobs(boolean v) {
        hideOldMobs = v;
    }

}
