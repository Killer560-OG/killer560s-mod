package com.killer560.hub.luck;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ModLog;
import net.minecraft.util.Util;
import org.slf4j.Logger;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The bundled drop table ({@code assets/killer560smod/rngtracker/drop-table.json}), built from the SkyBlock wiki by
 * {@code tools/rng-table/build_table.py}; the file's {@code notes} say what each number means.
 *
 * <p>An ACTIVITY is one countable attempt ({@code chest:F7:Bedrock}, {@code slayer:revenant:5}, or {@code untracked} for
 * drops whose attempts are not counted). A DROP is an item of one activity with its chance per attempt; its key is
 * {@code activity + "|" + name}.
 */
public final class DropTable {

    private static final Logger LOGGER = ModLog.get("killer560smod-luck");
    static final String RESOURCE = "/assets/killer560smod/rngtracker/drop-table.json";

    public record Activity(String key, String label, String group, String url) {
    }

    /**
     * @param chance    base chance per attempt (chests: the wiki's "No Bonuses" average; slayers: every drop unlocked,
     *                  no Magic Find); NaN for an untracked drop
     * @param chanceMax chests: the wiki's "S+ Max Bonuses" average; NaN when the table has none
     * @param mf        Magic Find raises it (flag for chests and the like; every mob and slayer drop is raised)
     * @param loot      a mob drop the old Looting raised (no longer applied)
     * @param mob       for a mob drop, the mob's name as its nametag shows it (the page title less any "(...)")
     * @param level     for a mob drop, the table's mob level (0 when the page gives none)
     */
    public record Drop(String name, String activity, double chance, double chanceMax, int req, boolean mf,
                       String category, String chanceText, String mob, int level) {
        public String key() {
            return activity + "|" + name;
        }

        public boolean tracked() {
            return !Double.isNaN(chance);
        }
    }

    private static final Pattern BOOK = Pattern.compile("^Enchanted Book \\((.+) (I|II|III|IV|V|VI|VII|VIII|IX|X)\\)$");
    private static final List<String> ROMAN = List.of("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X");
    private static final Pattern BOOK_ID = Pattern.compile("^ENCHANTMENT_(.+)_(\\d{1,2})$");
    private static final Pattern PET_NAME = Pattern.compile("^\\[Lvl \\d{1,3}] (.+)$");
    /** What Hypixel puts before a starred or runic mob's name ("Flaming Skeleton Master"). */
    private static final Pattern AFFIX = Pattern.compile("^(?:Runic|Flaming|Stormy|Fortified|Healthy|Speedy|Healing|Golden) ");

    private static volatile DropTable instance;
    private static boolean reading;

    private final Map<String, Activity> activities;
    private final List<Drop> drops;
    private final Map<String, Drop> byKey = new HashMap<>();
    private final Map<String, List<Drop>> byActivity = new HashMap<>();
    private final Map<String, List<Drop>> byName = new HashMap<>();
    /** Activity + "|" + normalized name. */
    private final Map<String, Drop> byActivityName = new HashMap<>();
    /** {@link #bookKey} of an enchantment and level -> the table's book name. */
    private final Map<String, String> bookNames = new HashMap<>();
    private final List<String> notes;
    private final Map<String, List<String>> byMob = new HashMap<>();
    private final Map<String, Integer> mobLevel = new HashMap<>();
    /** Chest activity -> {quality with no bonuses, quality at S+ Max Bonuses} (wiki Dungeon Reward Chest). */
    private final Map<String, double[]> quality = new HashMap<>();

    private DropTable(Map<String, Activity> activities, List<Drop> drops, List<String> notes) {
        this.activities = Collections.unmodifiableMap(activities);
        this.drops = List.copyOf(drops);
        this.notes = List.copyOf(notes);
        for (Drop d : drops) {
            byKey.put(d.key(), d);
            byActivity.computeIfAbsent(d.activity(), k -> new ArrayList<>()).add(d);
            byName.computeIfAbsent(normalize(d.name()), k -> new ArrayList<>()).add(d);
            byActivityName.putIfAbsent(d.activity() + "|" + normalize(d.name()), d);
            Matcher book = BOOK.matcher(d.name());
            if (book.matches()) {
                bookNames.put(bookKey(book.group(1), ROMAN.indexOf(book.group(2)) + 1), d.name());
            }
            if (!d.mob().isEmpty()) {
                List<String> acts = byMob.computeIfAbsent(normalize(d.mob()), k -> new ArrayList<>());
                if (!acts.contains(d.activity())) {
                    acts.add(d.activity());
                    mobLevel.put(d.activity(), d.level());
                }
            }
        }
    }

    public static DropTable get() {
        DropTable t = instance;
        if (t == null) {
            synchronized (DropTable.class) {
                t = instance;
                if (t == null) {
                    t = load();
                    instance = t;
                }
            }
        }
        return t;
    }

    /** For the tick: the table, or null while a background thread reads it (440 KB, 25 to 35 ms for the frame that did it). */
    static DropTable ready() {
        if (instance == null && !reading) {
            reading = true;
            Util.backgroundExecutor().execute(DropTable::get);
        }
        return instance;
    }

    private static DropTable load() {
        try (InputStream in = DropTable.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                LOGGER.error("[Luck] {} is missing from the jar", RESOURCE);
                return new DropTable(Map.of(), List.of(), List.of());
            }
            return parse(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject());
        } catch (Exception e) {
            LOGGER.error("[Luck] Could not read {}", RESOURCE, e);
            return new DropTable(Map.of(), List.of(), List.of());
        }
    }

    static DropTable parse(JsonObject root) {
        Map<String, Activity> acts = new LinkedHashMap<>();
        JsonObject a = root.getAsJsonObject("activities");
        for (String key : a.keySet()) {
            JsonObject o = a.getAsJsonObject(key);
            acts.put(key, new Activity(key, str(o, "label", key), str(o, "group", "Other"), str(o, "url", "")));
        }
        List<Drop> out = new ArrayList<>();
        for (JsonElement e : root.getAsJsonArray("drops")) {
            JsonObject o = e.getAsJsonObject();
            out.add(new Drop(str(o, "name", "?"), str(o, "activity", "untracked"), num(o, "chance"), num(o, "chanceMax"),
                    o.has("req") ? o.get("req").getAsInt() : 0,
                    o.has("mf") && o.get("mf").getAsBoolean(), str(o, "cat", "other"), str(o, "chanceText", ""),
                    str(o, "mob", ""), o.has("level") ? o.get("level").getAsInt() : 0));
        }
        List<String> notes = new ArrayList<>();
        if (root.has("notes")) {
            root.getAsJsonArray("notes").forEach(n -> notes.add(n.getAsString()));
        }
        DropTable t = new DropTable(acts, out, notes);
        if (root.has("quality")) {
            JsonObject q = root.getAsJsonObject("quality");
            for (String k : q.keySet()) {
                t.quality.put(k, new double[]{q.getAsJsonArray(k).get(0).getAsDouble(), q.getAsJsonArray(k).get(1).getAsDouble()});
            }
        }
        return t;
    }

    /** The S+ rank's chest quality factor (x1.05, wiki Quality Formula). */
    public static final double S_PLUS_FACTOR = 1.05;
    /** Score that earns the S+ factor. */
    public static final int S_PLUS_SCORE = 300;

    public double bonusShare(String activity, boolean sPlus, int treasure, int bossLuck) {
        return LuckBonuses.share(quality.get(activity), sPlus, treasure, bossLuck);
    }

    private static String str(JsonObject o, String k, String def) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : def;
    }

    private static double num(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsDouble() : Double.NaN;
    }

    public List<Drop> drops() {
        return drops;
    }

    public List<String> notes() {
        return notes;
    }

    public Activity activity(String key) {
        Activity a = activities.get(key);
        return a != null ? a : new Activity(key, key, "Other", "");
    }

    public Map<String, Activity> activities() {
        return activities;
    }

    public Drop byKey(String key) {
        return byKey.get(key);
    }

    public List<Drop> ofActivity(String activity) {
        return byActivity.getOrDefault(activity, List.of());
    }

    /** Every table drop with this name (any activity), by {@link #normalize}d name. */
    public List<Drop> named(String name) {
        return byName.getOrDefault(normalize(name), List.of());
    }

    /**
     * The activity of a mob with this nametag name ("Zealot") and level (0 = unknown): the table whose level matches, else
     * the page named exactly so ("Blaze", not "Blaze (Minion Mob)"), else the first. A name the table lacks is tried again
     * without its starred or runic word. In a dungeon only Dungeon Mobs count: the Blazes of the Blaze puzzle are not the
     * Blazes of the Crimson Isle. Null for a mob the table lacks.
     */
    public String mobActivity(String name, int level, boolean dungeon) {
        String n = name.trim();
        List<String> acts = byMob.get(normalize(n));
        for (Matcher m = AFFIX.matcher(n); acts == null && m.find(); m = AFFIX.matcher(n)) {
            n = n.substring(m.end());
            acts = byMob.get(normalize(n));
        }
        if (acts != null && dungeon) {
            acts = acts.stream().filter(a -> "Dungeon Mobs".equals(activity(a).group())).toList();
        }
        if (acts == null || acts.isEmpty()) {
            return null;
        }
        if (level > 0) {
            for (String a : acts) {
                if (mobLevel.getOrDefault(a, 0) == level) {
                    return a;
                }
            }
        }
        String exact = "mob:" + n;
        for (String a : acts) {
            if (a.equalsIgnoreCase(exact) || a.regionMatches(true, 0, exact + ":", 0, exact.length() + 1)) {
                return a;
            }
        }
        return acts.get(0);
    }

    public String mobActivity(String name, int level) {
        return mobActivity(name, level, false);
    }

    /**
     * Whether an activity's attempts come only from a claim (a dungeon or Kuudra chest, a Nucleus bundle, an
     * experiment), so a drop line or a pickup is never its drop.
     */
    public static boolean claimOnly(String activity) {
        return activity.startsWith("chest:") || activity.startsWith("kuudra:") || activity.equals("nucleus")
                || activity.startsWith("experiment:");
    }

    private static final Pattern PIECE = Pattern.compile("^(.+) (?:Helmet|Chestplate|Leggings|Boots)$");

    /** The table's name for an announced drop: a dungeon mob's armor comes as one piece but the table holds one "Armor Piece" row. */
    public String tableName(String name) {
        String n = name.trim();
        if (!named(n).isEmpty()) {
            return name;
        }
        Matcher m = PIECE.matcher(n);
        for (String as : new String[]{m.matches() ? m.group(1) + " Armor Piece" : n, n + " Pet", "Enchanted Book (" + n + ")",
                n.replaceFirst(" Rune I{1,3}$", " Rune")}) {
            if (!named(as).isEmpty()) {
                return as;
            }
        }
        return name;
    }

    /**
     * The table's name for an item of a claimed chest. The Croesus log names every book "Enchanted Book" and says which one
     * in its id (ENCHANTMENT_ULTIMATE_WISE_2), a pet "[Lvl 1] Spirit", and a stack "Power Dragon Shard x1".
     */
    public String claimName(String name, String id) {
        Matcher book = BOOK_ID.matcher(id == null ? "" : id);
        if (book.matches()) {
            return bookNames.getOrDefault(bookKey(book.group(1), Integer.parseInt(book.group(2))), name);
        }
        Matcher pet = PET_NAME.matcher(name);
        return pet.matches() ? pet.group(1) + " Pet" : named(name).isEmpty() ? name.replaceFirst(" x\\d{1,6}$", "") : name;
    }

    /** "ULTIMATE_WISE", 2 and "Ultimate Wise", 2 -> "wise2" (the wiki and the ids disagree on the "Ultimate"). */
    private static String bookKey(String enchant, int level) {
        return enchant.toLowerCase(Locale.ROOT).replace("ultimate", "").replaceAll("[^a-z]", "") + level;
    }

    /** The drop called {@code name} in {@code activity}, or null. */
    public Drop find(String activity, String name) {
        return byActivityName.get(activity + "|" + normalize(name));
    }

    /**
     * The name as the table and chat both spell it: formatting codes, the rune diamond, a "Shiny " prefix and an
     * amount ("2x ") dropped, case and spacing folded. Item names hold apostrophes and digits, which are kept.
     */
    public static String normalize(String name) {
        if (name == null) {
            return "";
        }
        String s = name.replaceAll("§.", "").replace('◆', ' ').trim();
        s = s.replaceFirst("^\\d{1,4}x ", "");
        s = s.replaceFirst("^(?i)shiny ", "");
        return s.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }
}
