package com.killer560.hub.profileviewer.data;

import com.killer560.hub.itemrarity.ItemRarity;
import com.killer560.hub.util.Backoff;
import com.killer560.hub.util.ModNet;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * XP -> level tables taken from the data skyblock-pv loads: skills (a bundled snapshot of Hypixel's skills resource, replaced by a live
 * copy fetched once per session) and Catacombs / class XP, slayers and the pet XP curve (meowdding-repo repo/pv, bundled as-is).
 */
public final class LevelTables {

    private static final Logger LOGGER = ModLog.get("killer560smod-profileviewer");
    private static final String BASE = "/assets/killer560smod/profileviewer/";

    public record Skill(String id, String name, int maxLevel, long[] totalXp) {
    }

    public record Slayer(String key, String name, String apiId, long[] leveling, int[] bossXp) {
    }

    public record Level(int level, double progress, long xpIntoLevel, long xpForLevel, boolean maxed) {
        public double fractional() { return maxed ? level : level + progress; }
    }

    private static volatile Map<String, Skill> skills = Map.of();
    private static long[] catacombsXp = new long[0];
    private static long catacombsOverflow = 200_000_000L;
    private static Map<String, Slayer> slayers = Map.of();
    private static final int PET_HARD_CAP = 200;
    private static int[] petRarityOffsets = {0, 6, 11, 16, 20, 20};
    private static int[] petXpCurve = new int[0];
    private static Map<String, PetOverwrite> petOverwrites = Map.of();
    /** When the live skills are next asked for; never again once in flight or in. */
    private static volatile long liveSkillsDue;
    private static int liveSkillsFailures;
    private static boolean loaded = false;

    private record PetOverwrite(int[] xpCurve, int[] rarityOffsets, int levelCap) {
    }

    private LevelTables() {
    }

    public static synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        try {
            JsonObject obj = read("skills.json");
            if (obj != null) {
                skills = parseSkills(obj.getAsJsonObject("skills"));
            }
        } catch (Exception e) {
            LOGGER.warn("[ProfileViewer] bundled skills table unreadable", e);
        }
        try {
            JsonObject obj = read("catacombs.json");
            if (obj != null) {
                catacombsXp = toLongs(obj.getAsJsonArray("experience"));
                catacombsOverflow = obj.get("experience_per_overflow").getAsLong();
            }
        } catch (Exception e) {
            LOGGER.warn("[ProfileViewer] bundled catacombs table unreadable", e);
        }
        try {
            JsonObject obj = read("slayers.json");
            if (obj != null) {
                Map<String, Slayer> out = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> e : obj.getAsJsonObject("slayers").entrySet()) {
                    JsonObject s = e.getValue().getAsJsonObject();
                    out.put(e.getKey(), new Slayer(e.getKey(), s.get("name").getAsString(), s.get("id").getAsString(),
                            toLongs(s.getAsJsonArray("leveling")), toInts(s.getAsJsonArray("boss_xp"))));
                }
                slayers = Collections.unmodifiableMap(out);
            }
        } catch (Exception e) {
            LOGGER.warn("[ProfileViewer] bundled slayer table unreadable", e);
        }
        try {
            JsonObject obj = read("pets.json");
            if (obj != null) {
                petRarityOffsets = toInts(obj.getAsJsonArray("rarity_offsets"));
                petXpCurve = toInts(obj.getAsJsonArray("xp_curve"));
                Map<String, PetOverwrite> out = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> e : obj.getAsJsonObject("overwrites").entrySet()) {
                    JsonObject o = e.getValue().getAsJsonObject();
                    int[] curve = o.has("xp_curve") ? toInts(o.getAsJsonArray("xp_curve")) : null;
                    int[] offsets = o.has("rarity_offsets") ? toInts(o.getAsJsonArray("rarity_offsets")) : null;
                    int cap = o.has("level_cap") ? o.get("level_cap").getAsInt() : 100;
                    out.put(e.getKey().toUpperCase(Locale.ROOT), new PetOverwrite(curve, offsets, cap));
                }
                petOverwrites = out;
            }
        } catch (Exception e) {
            LOGGER.warn("[ProfileViewer] bundled pet table unreadable", e);
        }
        requestLiveSkills();
    }

    /** One background refresh per session from Hypixel's keyless skills resource; a failed one is tried again while skills are read. */
    private static void requestLiveSkills() {
        if (System.currentTimeMillis() < liveSkillsDue) return;
        synchronized (LevelTables.class) {
            if (System.currentTimeMillis() < liveSkillsDue) return;
            liveSkillsDue = Long.MAX_VALUE;
        }
        ProfileViewerApi.getKeylessJson(ModNet.url("hypixel", "https://api.hypixel.net/v2/resources/skyblock/skills")).thenAccept(json -> {
            if (json == null || !json.has("skills")) {
                liveSkillsDue = System.currentTimeMillis() + Backoff.drawRetryMs(++liveSkillsFailures);
            } else {
                applyLiveSkills(json);
            }
        });
    }

    private static void applyLiveSkills(JsonObject json) {
        if (json == null || !json.has("skills") || !json.get("skills").isJsonObject()) return;
        try {
            JsonObject in = json.getAsJsonObject("skills");
            JsonObject converted = new JsonObject();
            for (Map.Entry<String, JsonElement> e : in.entrySet()) {
                JsonObject s = e.getValue().getAsJsonObject();
                JsonObject c = new JsonObject();
                c.addProperty("name", s.get("name").getAsString());
                c.addProperty("maxLevel", s.get("maxLevel").getAsInt());
                JsonArray xp = new JsonArray();
                for (JsonElement lvl : s.getAsJsonArray("levels")) {
                    xp.add(lvl.getAsJsonObject().get("totalExpRequired").getAsLong());
                }
                c.add("xp", xp);
                converted.add(e.getKey(), c);
            }
            Map<String, Skill> parsed = parseSkills(converted);
            if (!parsed.isEmpty() && covers(parsed, skills)) {
                skills = parsed;
            } else {
                LOGGER.warn("[ProfileViewer] live skills table incomplete, keeping the bundled copy");
            }
        } catch (Exception e) {
            LOGGER.debug("[ProfileViewer] live skills table unparseable, keeping bundled copy");
        }
    }

    /** True when {@code live} has every skill of {@code known} with no fewer levels, each costing more than the last. */
    private static boolean covers(Map<String, Skill> live, Map<String, Skill> known) {
        for (Map.Entry<String, Skill> e : known.entrySet()) {
            Skill s = live.get(e.getKey());
            if (s == null || s.maxLevel() < e.getValue().maxLevel() || s.totalXp().length < e.getValue().totalXp().length) return false;
            for (int i = 1; i < s.totalXp().length; i++) {
                if (s.totalXp()[i] <= s.totalXp()[i - 1]) return false;
            }
        }
        return true;
    }

    private static Map<String, Skill> parseSkills(JsonObject obj) {
        Map<String, Skill> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            JsonObject s = e.getValue().getAsJsonObject();
            out.put(e.getKey().toUpperCase(Locale.ROOT), new Skill(e.getKey().toUpperCase(Locale.ROOT),
                    s.get("name").getAsString(), s.get("maxLevel").getAsInt(), toLongs(s.getAsJsonArray("xp"))));
        }
        return Collections.unmodifiableMap(out);
    }

    private static JsonObject read(String file) throws Exception {
        try (InputStream in = LevelTables.class.getResourceAsStream(BASE + file)) {
            if (in == null) {
                LOGGER.warn("[ProfileViewer] missing bundled resource {}", file);
                return null;
            }
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static long[] toLongs(JsonArray arr) {
        long[] out = new long[arr.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = arr.get(i).getAsLong();
        }
        return out;
    }

    private static int[] toInts(JsonArray arr) {
        int[] out = new int[arr.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = arr.get(i).getAsInt();
        }
        return out;
    }


    /** Skill ids in display order (the reference order), keyed without the {@code SKILL_} prefix. */
    public static final List<String> SKILL_ORDER = List.of(
            "FARMING", "MINING", "COMBAT", "FORAGING", "FISHING", "ENCHANTING",
            "ALCHEMY", "CARPENTRY", "TAMING", "HUNTING", "RUNECRAFTING", "SOCIAL");

    /** skyblock-pv's MainScreen leaves these two out of the skill average. */
    public static boolean countsForAverage(String skillId) {
        return !"RUNECRAFTING".equals(skillId) && !"SOCIAL".equals(skillId);
    }

    public static Skill skill(String id) {
        ensureLoaded();
        requestLiveSkills();
        return skills.get(id);
    }

    /** @param cap the profile-specific level cap (farming/taming/foraging raise theirs), or -1 for the
     *             table's own max level. */
    public static Level skillLevel(String id, long xp, int cap) {
        Skill s = skill(id);
        if (s == null || s.totalXp().length == 0) return new Level(0, 0, xp, 0, false);
        int max = Math.min(s.totalXp().length, cap > 0 ? cap : s.maxLevel());
        return cumulative(s.totalXp(), xp, max);
    }

    /** First level past the published table, and its cost: 7,000,000 + 600,000 (the constants). */
    static final long OVERFLOW_FIRST_COST = 7_600_000L;
    static final long OVERFLOW_SLOPE = 600_000L;

    /**
     * The level this XP would reach with NO cap at all: every skill on the standard 60-level curve walks that table to 60 whatever its own
     * cap, then levels past 60 as the reference does (level 61 costs 7,600,000 XP, each next 600,000 more, the step doubling at every multiple of ten).
     * Runecrafting and Social have their own short tables and no overflow.
     */
    public static int uncappedSkillLevel(String id, long xp) {
        return (int) uncappedSkillLevelExact(id, xp);
    }

    /** {@link #uncappedSkillLevel} with the progress into the next level as the decimals, cut (never rounded up) to two
     *  places by the caller's {@link #levelText}. */
    public static double uncappedSkillLevelExact(String id, long xp) {
        Skill s = skill(id);
        if (s == null || s.totalXp().length == 0) return 0;
        long[] t = s.totalXp();
        if ("RUNECRAFTING".equals(id) || "SOCIAL".equals(id)) {
            Level l = cumulative(t, xp, t.length);
            return l.level() + (l.maxed() ? 0 : l.progress());
        }
        Skill standard = skill("COMBAT");
        if (standard != null && standard.totalXp().length > t.length) {
            t = standard.totalXp();
        }
        Level within = cumulative(t, xp, t.length);
        if (!within.maxed()) return within.level() + within.progress();
        int level = t.length;
        long remaining = xp - t[t.length - 1];
        long slope = OVERFLOW_SLOPE;
        long next = OVERFLOW_FIRST_COST;
        while (remaining >= next && level < 100_000) {
            level++;
            remaining -= next;
            next += slope;
            if (level % 10 == 0) {
                slope *= 2;
            }
        }
        return level + (double) remaining / next;
    }

    /** "50.55": the level and two decimals of progress, cut not rounded (a skill at 50.999 never reads 51.00). */
    public static String levelText(double exact) {
        long hundredths = (long) Math.floor(exact * 100 + 1e-6);
        return hundredths / 100 + "." + String.format(java.util.Locale.ROOT, "%02d", hundredths % 100);
    }

    /** Level from a cumulative table where {@code table[i]} is the total XP needed for level i+1. */
    public static Level cumulative(long[] table, long xp, int maxLevel) {
        int level = 0;
        while (level < maxLevel && level < table.length && xp >= table[level]) {
            level++;
        }
        if (level >= maxLevel || level >= table.length) {
            long prev = level == 0 ? 0 : table[Math.min(level, table.length) - 1];
            return new Level(level, 1, xp - prev, 0, true);
        }
        long prev = level == 0 ? 0 : table[level - 1];
        long need = table[level] - prev;
        double progress = need <= 0 ? 1 : Math.max(0, Math.min(1, (double) (xp - prev) / need));
        return new Level(level, progress, xp - prev, need, false);
    }


    /** Catacombs and class levels share the one table. Past 50 the overflow levels use a flat
     *  {@code experience_per_overflow} step (skyblock-pv's "withOverflow"). */
    public static Level catacombsLevel(long xp, boolean overflow) {
        ensureLoaded();
        Level base = cumulative(catacombsXp, xp, catacombsXp.length);
        // Empty table (bundled resource unreadable) reports "maxed" at level 0 - never index it.
        if (!base.maxed() || !overflow || catacombsOverflow <= 0 || catacombsXp.length == 0) return base;
        long over = xp - catacombsXp[catacombsXp.length - 1];
        int extra = (int) (over / catacombsOverflow);
        long into = over % catacombsOverflow;
        return new Level(catacombsXp.length + extra, (double) into / catacombsOverflow, into, catacombsOverflow, false);
    }


    /** Total Catacombs XP for {@code level} (capped at the table's last level), 0 for level 0. */
    public static long catacombsXpTo(int level) {
        ensureLoaded();
        int i = Math.min(level, catacombsXp.length) - 1;
        return i < 0 ? 0 : catacombsXp[i];
    }

    public static List<Slayer> slayers() {
        ensureLoaded();
        return new ArrayList<>(slayers.values());
    }

    public static Level slayerLevel(Slayer slayer, long xp) {
        return cumulative(slayer.leveling(), xp, slayer.leveling().length);
    }


    public static final List<String> RARITIES = List.of(
            "COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE", "SPECIAL", "VERY_SPECIAL");

    public static int rarityIndex(String tier) {
        int i = RARITIES.indexOf(tier == null ? "" : tier.toUpperCase(Locale.ROOT));
        return Math.max(0, i);
    }

    public static int rarityColor(String tier) {
        ItemRarity rarity = ItemRarity.byName(tier);
        return rarity == null ? 0xFFFFFF : rarity.rgb;
    }

    /** skyblock-pv {@code PetsData}: curve = xp_curve.drop(offset(rarity)).take(levelCap - 1), cumulative
     *  from 0; level = index of the last cumulative value <= exp, + 1. */
    public static Level petLevel(String type, String tier, double exp) {
        long[] cum = petCumulativeXp(type, tier);
        long xp = (long) exp;
        int idx = 0;
        for (int i = 0; i < cum.length; i++) {
            if (cum[i] <= xp) {
                idx = i;
            }
        }
        int level = idx + 1;
        if (idx >= cum.length - 1) return new Level(level, 1, xp - cum[cum.length - 1], 0, true);
        long need = cum[idx + 1] - cum[idx];
        return new Level(level, need <= 0 ? 1 : (double) (xp - cum[idx]) / need, xp - cum[idx], need, false);
    }

    /** Total pet XP to reach each level: {@code [0]} is level 1 (0 XP), the last entry the pet's max level (100, or
     *  200 for the dragons whose overwrite caps there). */
    public static long[] petCumulativeXp(String type, String tier) {
        return petCumulativeXp(type, tier, false);
    }

    /** The level this pet would be at if its cap did not stop it (Total XP continued along the same rarity curve, which the
     *  200-level dragons use to the end), or 0 when its XP is at or under the cap's. */
    public static int petUncappedLevel(String type, String tier, double exp) {
        long[] cum = petCumulativeXp(type, tier, true);
        int level = 0;
        for (int i = 0; i < cum.length; i++) {
            if (cum[i] <= (long) exp) level = i + 1;
        }
        return level > petLevel(type, tier, exp).level() ? level : 0;
    }

    private static long[] petCumulativeXp(String type, String tier, boolean past) {
        ensureLoaded();
        PetOverwrite ow = petOverwrites.get(type == null ? "" : type.toUpperCase(Locale.ROOT));
        int[] curve = ow != null && ow.xpCurve() != null ? ow.xpCurve() : petXpCurve;
        int[] offsets = ow != null && ow.rarityOffsets() != null ? ow.rarityOffsets() : petRarityOffsets;
        int cap = ow != null ? ow.levelCap() : 100;
        int rarity = Math.min(rarityIndex(tier), Math.max(0, offsets.length - 1));
        int offset = offsets.length == 0 ? 0 : offsets[rarity];
        int have = Math.max(0, curve.length - offset);
        // Past the table (an estimate: Hypixel's 200-level dragons repeat their last step) every level costs the last step.
        int len = past ? Math.max(have, PET_HARD_CAP - 1) : Math.max(0, Math.min(cap - 1, have));
        long[] cum = new long[len + 1];
        for (int i = 0; i < len; i++) {
            cum[i + 1] = cum[i] + (have == 0 ? 0 : curve[offset + Math.min(i, have - 1)]);
        }
        return cum;
    }
}
