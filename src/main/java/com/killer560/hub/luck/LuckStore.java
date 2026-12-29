package com.killer560.hub.luck;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.croesus.CroesusProfitLog;
import com.killer560.hub.gui.profit.ProfitScope;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * How Lucky Are You's records, in the shared store ({@link RecordCatalog#LUCK}, one file per account). Per Skyblock
 * profile: attempts per activity, expected drops (plain and at the attempt's Magic Find), and drops got. Dungeon chests
 * are worked out from the Croesus claim log ({@link CroesusProfitLog#allClaims}), not stored here.
 *
 * <p>All public methods are synchronized; writes go to the shared store on {@link SharedWriter}.
 */
public final class LuckStore {

    /** Attempts per activity, and per drop key the expected drops (plain and with bonuses) and the drops got. */
    static class Counters {
        final Map<String, Long> attempts = new HashMap<>();
        final Map<String, Double> exp = new HashMap<>();
        final Map<String, Double> expMf = new HashMap<>();
        final Map<String, Long> got = new HashMap<>();

        void read(JsonObject o) {
            readLongs(o, "attempts", attempts);
            readDoubles(o, "exp", exp);
            readDoubles(o, "expMf", expMf);
            readLongs(o, "got", got);
        }

        void write(JsonObject o) {
            o.add("attempts", numbers(attempts));
            o.add("exp", numbers(exp));
            o.add("expMf", numbers(expMf));
            o.add("got", numbers(got));
        }
    }

    /** One profile's counters. Its own maps hold everything but mobs, and the mobs an older file counted there. */
    static final class Bucket extends Counters {
        /** Mob kills and drops. */
        final Counters mobs = new Counters();
        /** Slayer level per boss ("revenant" -> 7), read from Hypixel's "Zombie Slayer LVL 7" line after a kill, and the
         *  {@link #bonus} levels. */
        final Map<String, Long> levels = new HashMap<>();
        /** RNG Meter per meter key ("slayer:revenant"): the selected drop, stored meter XP and the XP it needs. */
        final Map<String, Meter> meters = new HashMap<>();
    }

    /** One RNG Meter: its selected drop, the meter XP stored toward it and the XP that fills it. */
    public record Meter(String item, long xp, long required) {
        public double progress() {
            return required <= 0 ? 0 : Math.min(1.0, xp / (double) required);
        }
    }

    /** One drop as it happened. */
    public record LogEntry(long atMs, String drop, int amount, String source, int magicFind, String profile) {
    }

    private static final Map<String, Bucket> PROFILES = new LinkedHashMap<>();
    private static final List<LogEntry> LOG = new ArrayList<>();
    /** The last Magic Find printed on a drop line per activity, and under "" the last of all (pets add their own bonus). */
    private static final Map<String, Integer> SEEN_MF = new HashMap<>();
    private static boolean loaded;
    private static int revision;
    /** The account's file, from {@link #load}: looking it up reads the disk, so a kill never does. */
    private static SharedFile file;
    /** A save waits for the writer; it takes everything counted until its turn. */
    private static boolean savePending;

    private LuckStore() {
    }

    public static synchronized void load() {
        flushPending();
        file = SharedRecords.file(RecordCatalog.LUCK);
        adopt(SharedRecords.load(file));
    }

    /** Drops the last account's counts at once, so none is saved to the new account's file, then reads that one. */
    static synchronized void accountChanged() {
        flushPending();
        loaded = false;
        revision++;
        PROFILES.clear();
        LOG.clear();
        SEEN_MF.clear();
        prefetch();
    }

    /** The last counts of the account before an account switch go to its own file. */
    private static void flushPending() {
        if (savePending) {
            savePending = false;
            JsonObject before = toJson();
            SharedFile its = file;
            SharedWriter.submit(() -> SharedRecords.save(its, before));
        }
    }

    /** Reads the store off the client thread (world join); used first, it reads in place. */
    public static void prefetch() {
        if (!loaded) {
            SharedWriter.submit(() -> {
                SharedFile f = SharedRecords.file(RecordCatalog.LUCK);
                JsonObject root = SharedRecords.load(f);
                synchronized (LuckStore.class) {
                    if (!loaded) {
                        file = f;
                        adopt(root);
                    }
                }
            });
        }
    }

    private static void adopt(JsonObject root) {
        loaded = true;
        revision++;
        PROFILES.clear();
        LOG.clear();
        SEEN_MF.clear();
        if (root.has("profiles") && root.get("profiles").isJsonObject()) {
            JsonObject ps = root.getAsJsonObject("profiles");
            for (String p : ps.keySet()) {
                JsonObject o = ps.getAsJsonObject(p);
                Bucket b = new Bucket();
                b.read(o);
                if (o.has("mobs") && o.get("mobs").isJsonObject()) {
                    b.mobs.read(o.getAsJsonObject("mobs"));
                }
                readLongs(o, "levels", b.levels);
                if (o.has("meters") && o.get("meters").isJsonObject()) {
                    JsonObject ms = o.getAsJsonObject("meters");
                    for (String k : ms.keySet()) {
                        try {
                            JsonObject m = ms.getAsJsonObject(k);
                            b.meters.put(k, new Meter(str(m, "item"), m.get("xp").getAsLong(), m.get("required").getAsLong()));
                        } catch (RuntimeException ignored) {
                            // a hand-edited meter; it is read again from the next RNG Meter menu
                        }
                    }
                }
                PROFILES.put(p, b);
            }
        }
        if (root.has("log") && root.get("log").isJsonArray()) {
            for (JsonElement e : root.getAsJsonArray("log")) {
                try {
                    JsonObject o = e.getAsJsonObject();
                    LOG.add(new LogEntry(o.get("atMs").getAsLong(), o.get("drop").getAsString(),
                            o.has("amount") ? o.get("amount").getAsInt() : 1, str(o, "source"),
                            o.has("mf") ? o.get("mf").getAsInt() : 0, str(o, "profile")));
                } catch (RuntimeException ignored) {
                    // a hand-edited entry; the counters still hold its drop
                }
            }
            LOG.forEach(LuckStore::seeMagicFind);
        }
    }

    private static void seeMagicFind(LogEntry l) {
        if (l.magicFind() > 0 && "chat".equals(l.source()) && !l.drop().endsWith(" Pet")) {
            int bar = l.drop().lastIndexOf('|');
            SEEN_MF.put(bar > 0 ? l.drop().substring(0, bar) : "", l.magicFind());
            SEEN_MF.put("", l.magicFind());
        }
    }

    /** The last Magic Find a drop line of {@code activity} showed ("" = any), 0 for none. */
    static synchronized int seenMagicFind(String activity) {
        ensure();
        return SEEN_MF.getOrDefault(activity, 0);
    }

    private static void ensure() {
        if (!loaded) {
            load();
        }
    }

    public static synchronized int revision() {
        return revision;
    }

    /** One attempt at {@code activity} at {@code magicFind}% and nothing else raising the odds. */
    public static synchronized void attempt(String activity, int magicFind) {
        attempt(activity, LuckMath.Bonus.mf(magicFind));
    }

    /** One attempt at {@code activity}: adds every unlocked table drop's chance, plain to "exp" and with {@code bonus} to "expMf". A drop above his slayer level adds nothing. */
    public static synchronized void attempt(String activity, LuckMath.Bonus bonus) {
        ensure();
        Counters b = counters(ProfitScope.currentSkyblockProfile(), activity);
        b.attempts.merge(activity, 1L, Long::sum);
        for (DropTable.Drop d : DropTable.get().ofActivity(activity)) {
            if (!d.tracked() || !LuckMath.unlocked(d, bonus)) {
                continue;
            }
            b.exp.merge(d.key(), d.chance(), Double::sum);
            b.expMf.merge(d.key(), LuckMath.adjusted(d, bonus), Double::sum);
        }
        revision++;
        saveAsync();
    }

    /** His slayer level for {@code boss} on this profile, -1 when no level line was seen yet. */
    public static synchronized int slayerLevel(String boss) {
        ensure();
        Long v = bucket(ProfitScope.currentSkyblockProfile()).levels.get(boss);
        return v == null ? -1 : v.intValue();
    }

    public static synchronized void setSlayerLevel(String boss, int level) {
        ensure();
        Long old = bucket(ProfitScope.currentSkyblockProfile()).levels.put(boss, (long) level);
        if (old == null || old != level) {
            revision++;
            saveAsync();
        }
    }

    /** The chest bonuses: the best Treasure accessory (1 Talisman to 3 Artifact) and the Boss Luck perk. */
    static final String TREASURE = "treasure", BOSS_LUCK = "bossLuck";

    /** The best level of a chest bonus read on this account's {@code profile}, 0 for none. */
    static synchronized int bonus(String profile, String name) {
        ensure();
        Bucket b = PROFILES.get(profile);
        return b == null ? 0 : b.levels.getOrDefault(name, 0L).intValue();
    }

    /** Both bonuses only ever go up, so the best read is kept; true when it rose. */
    static synchronized boolean raiseBonus(String profile, String name, int level) {
        if (level <= bonus(profile, name)) {
            return false;
        }
        bucket(profile).levels.put(name, (long) level);
        revision++;
        saveAsync();
        return true;
    }

    /** The RNG Meter remembered for {@code meterKey} on this profile, or null. */
    public static synchronized Meter meter(String meterKey) {
        ensure();
        return bucket(ProfitScope.currentSkyblockProfile()).meters.get(meterKey);
    }

    public static synchronized void setMeter(String meterKey, Meter m) {
        ensure();
        Bucket b = bucket(ProfitScope.currentSkyblockProfile());
        Meter old = m == null ? b.meters.remove(meterKey) : b.meters.put(meterKey, m);
        if (!java.util.Objects.equals(old, m)) {
            revision++;
            saveAsync();
        }
    }

    /** A drop he got: {@code key} is a table key or {@code "<activity>|<name>"} for one the table does not have. */
    public static synchronized void drop(String key, int amount, String source, int magicFind) {
        ensure();
        String profile = ProfitScope.currentSkyblockProfile();
        counters(profile, key).got.merge(key, 1L, Long::sum);
        LogEntry entry = new LogEntry(System.currentTimeMillis(), key, Math.max(1, amount), source, magicFind, profile);
        LOG.add(entry);
        seeMagicFind(entry);
        revision++;
        saveAsync();
    }

    /** Where an attempt or drop of {@code key} (an activity or a drop key) is counted. */
    private static Counters counters(String profile, String key) {
        Bucket b = bucket(profile);
        return key.startsWith("mob:") ? b.mobs : b;
    }

    private static Bucket bucket(String profile) {
        return PROFILES.computeIfAbsent(profile == null ? ProfitScope.UNKNOWN : profile, k -> new Bucket());
    }

    /** The Skyblock profiles with records here or in his Croesus claims. */
    public static synchronized Collection<String> profiles() {
        ensure();
        TreeSet<String> out = new TreeSet<>(PROFILES.keySet());
        String id = ProfitScope.currentAccountId();
        for (CroesusProfitLog.Claim c : CroesusProfitLog.allClaims()) {
            if (c.key().matchesAccount(id)) {
                out.add(c.key().profile());
            }
        }
        return out;
    }

    public static synchronized List<LogEntry> recent(int max) {
        ensure();
        List<LogEntry> out = new ArrayList<>();
        for (int i = LOG.size() - 1; i >= 0 && out.size() < max; i--) {
            out.add(LOG.get(i));
        }
        return out;
    }

    /** One drop's numbers across the selected profiles. */
    public record Row(String key, String name, String activity, long attempts, double expected, double expectedBase,
                      long got, DropTable.Drop drop) {
        public double percentile() {
            return spread().percentile();
        }

        LuckMath.Spread spread() {
            return LuckMath.spread(got, expected, attempts);
        }
    }

    /** Totals over every row with something expected; {@code luck} is {@link LuckMath#overall}. */
    public record Summary(int drops, double expected, long got, double luck, int above, int below) {
    }

    /** Every drop with an attempt or a drop, for {@code profile} (null = every profile). Expected uses each slayer kill's Magic Find unless {@code plainOdds}. */
    public static synchronized List<Row> rows(String profile, boolean plainOdds) {
        ensure();
        String cacheKey = profile + "|" + plainOdds + "|" + revision + "|"
                + LuckConfig.getInstance().isAssumeAllBonuses() + "|" + CroesusProfitLog.revision()
                + "|" + ProfitScope.currentAccountId();
        if (cacheKey.equals(cachedKey)) {
            return cachedRows;
        }
        cachedRows = List.copyOf(computeRows(profile, plainOdds));
        cachedKey = cacheKey;
        return cachedRows;
    }

    private static String cachedKey;
    private static List<Row> cachedRows = List.of();

    /** Changes whenever the last {@link #rows} answer did. */
    static synchronized String rowsKey() {
        return cachedKey;
    }

    /** One drop's row as {@link #rows} would give it, without rebuilding every row (all Croesus claims) on the client thread. A chest key still goes through rows. */
    public static synchronized Row row(String profile, String key, boolean plainOdds) {
        if (key.startsWith("chest:")) {
            for (Row r : rows(profile, plainOdds)) {
                if (r.key().equals(key)) {
                    return r;
                }
            }
            return null;
        }
        ensure();
        int bar = key.lastIndexOf('|');
        String activity = bar > 0 ? key.substring(0, bar) : "untracked";
        long attempts = 0;
        long got = 0;
        double exp = 0;
        double expBase = 0;
        for (Map.Entry<String, Bucket> e : PROFILES.entrySet()) {
            if (profile != null && !profile.equals(e.getKey())) {
                continue;
            }
            for (Counters b : List.of(e.getValue(), e.getValue().mobs)) {
                attempts += b.attempts.getOrDefault(activity, 0L);
                got += b.got.getOrDefault(key, 0L);
                expBase += b.exp.getOrDefault(key, 0.0);
                exp += (plainOdds ? b.exp : b.expMf).getOrDefault(key, 0.0);
            }
        }
        if (got == 0 && exp == 0) {
            return null;
        }
        DropTable.Drop d = DropTable.get().byKey(key);
        String name = d != null ? d.name() : bar > 0 ? key.substring(bar + 1) : key;
        return new Row(key, name, activity, attempts, exp, expBase, got, d);
    }

    private static List<Row> computeRows(String profile, boolean plainOdds) {
        DropTable table = DropTable.get();
        Map<String, Long> attempts = new HashMap<>();
        Map<String, Double> exp = new HashMap<>();
        Map<String, Double> expBase = new HashMap<>();
        Map<String, Long> got = new HashMap<>();
        for (Map.Entry<String, Bucket> e : PROFILES.entrySet()) {
            if (profile != null && !profile.equals(e.getKey())) {
                continue;
            }
            for (Counters b : List.of(e.getValue(), e.getValue().mobs)) {
                b.attempts.forEach((k, v) -> attempts.merge(k, v, Long::sum));
                b.exp.forEach((k, v) -> expBase.merge(k, v, Double::sum));
                (plainOdds ? b.exp : b.expMf).forEach((k, v) -> exp.merge(k, v, Double::sum));
                b.got.forEach((k, v) -> got.merge(k, v, Long::sum));
            }
        }
        addChests(profile, attempts, exp, expBase, got);

        TreeSet<String> keys = new TreeSet<>(exp.keySet());
        keys.addAll(got.keySet());
        List<Row> out = new ArrayList<>();
        for (String k : keys) {
            DropTable.Drop d = table.byKey(k);
            int bar = k.lastIndexOf('|');
            String activity = bar > 0 ? k.substring(0, bar) : "untracked";
            String name = d != null ? d.name() : bar > 0 ? k.substring(bar + 1) : k;
            out.add(new Row(k, name, activity, attempts.getOrDefault(activity, 0L), exp.getOrDefault(k, 0.0),
                    expBase.getOrDefault(k, 0.0), got.getOrDefault(k, 0L), d));
        }
        return out;
    }

    /** Attempts per activity for the selected profiles (chests included). */
    public static synchronized Map<String, Long> attempts(String profile) {
        ensure();
        Map<String, Long> out = new HashMap<>();
        for (Map.Entry<String, Bucket> e : PROFILES.entrySet()) {
            if (profile == null || profile.equals(e.getKey())) {
                e.getValue().attempts.forEach((k, v) -> out.merge(k, v, Long::sum));
                e.getValue().mobs.attempts.forEach((k, v) -> out.merge(k, v, Long::sum));
            }
        }
        addChests(profile, out, new HashMap<>(), new HashMap<>(), new HashMap<>());
        return out;
    }

    /** Chests the last rows answer left out of the odds because their run's score is not known. */
    private static int chestsLeftOut;

    public static synchronized int chestsLeftOut() {
        return chestsLeftOut;
    }

    private static void addChests(String profile, Map<String, Long> attempts,
                                  Map<String, Double> exp, Map<String, Double> expBase, Map<String, Long> got) {
        DropTable table = DropTable.get();
        String id = ProfitScope.currentAccountId();
        chestsLeftOut = 0;
        for (CroesusProfitLog.Chest c : CroesusProfitLog.luckChests()) {
            if (!c.key().matchesAccount(id) || (profile != null && !profile.equals(c.key().profile()))) {
                continue;
            }
            if (c.score() < 0) {
                chestsLeftOut++; // no run score known: neither an attempt nor a drop, never a guess
                continue;
            }
            String floor = "Unknown".equals(c.floor()) ? inferFloor(table, c) : c.floor();
            String activity = "chest:" + floor + ":" + c.chest();
            List<DropTable.Drop> drops = table.ofActivity(activity);
            if (drops.isEmpty()) {
                if ("Unknown".equals(floor)) {
                    // Floor not known: one attempt at "chest:Unknown:<chest>" (no table, no expectation), its items as drops.
                    attempts.merge(activity, 1L, Long::sum);
                    for (CroesusProfitLog.LoggedItem item : c.items()) {
                        String name = table.claimName(item.name(), item.id());
                        if (!table.named(name).isEmpty()) {
                            got.merge(activity + "|" + name, 1L, Long::sum);
                        }
                    }
                }
                continue; // otherwise a chest the table has no page for
            }
            attempts.merge(activity, 1L, Long::sum);
            LuckConfig cfg = LuckConfig.getInstance();
            double share = table.bonusShare(activity, c.score() >= DropTable.S_PLUS_SCORE,
                    cfg.treasure(c.key().profile()), cfg.bossLuck(c.key().profile()));
            for (DropTable.Drop d : drops) {
                double base = d.chance();
                // The run's own score (300+ is S+) and the chest bonuses read from his profile.
                double used = !Double.isNaN(d.chanceMax()) ? base + share * (d.chanceMax() - base) : base;
                if (!Double.isNaN(base)) {
                    exp.merge(d.key(), used, Double::sum);
                    expBase.merge(d.key(), base, Double::sum);
                }
            }
            for (CroesusProfitLog.LoggedItem item : c.items()) {
                DropTable.Drop d = table.find(activity, table.claimName(item.name(), item.id()));
                if (d != null) {
                    got.merge(d.key(), 1L, Long::sum);
                }
            }
        }
    }

    /** The floor of a claim logged as "Unknown", told by its items: the one floor whose table holds every claimed item; "Unknown" when none or several fit. */
    static String inferFloor(DropTable table, CroesusProfitLog.Chest c) {
        java.util.Set<String> fits = null;
        String suffix = ":" + c.chest();
        for (CroesusProfitLog.LoggedItem item : c.items()) {
            java.util.Set<String> floors = new TreeSet<>();
            for (DropTable.Drop d : table.named(table.claimName(item.name(), item.id()))) {
                String a = d.activity();
                if (a.startsWith("chest:") && a.endsWith(suffix)) {
                    floors.add(a.substring(6, a.length() - suffix.length()));
                }
            }
            if (floors.isEmpty()) {
                continue; // not a table item of this chest on any floor
            }
            if (fits == null) {
                fits = floors;
            } else {
                fits.retainAll(floors);
            }
        }
        return fits != null && fits.size() == 1 ? fits.iterator().next() : "Unknown";
    }

    /** The screen's headline over {@code rows}: only rows with something expected count. */
    public static synchronized Summary summarize(List<Row> rows) {
        if (rows != cachedRows) {
            return computeSummary(rows);
        }
        if (summaryOf != rows) { // the Profit Tracker card asks every frame
            cachedSummary = computeSummary(rows);
            summaryOf = rows;
        }
        return cachedSummary;
    }

    private static List<Row> summaryOf;
    private static Summary cachedSummary;

    private static Summary computeSummary(List<Row> rows) {
        int n = 0;
        int above = 0;
        int below = 0;
        double exp = 0;
        long got = 0;
        List<LuckMath.Spread> spreads = new ArrayList<>();
        for (Row r : rows) {
            if (r.expected() <= 0) {
                continue;
            }
            n++;
            exp += r.expected();
            got += r.got();
            spreads.add(r.spread());
            if (r.got() > r.expected()) {
                above++;
            } else if (r.got() < r.expected()) {
                below++;
            }
        }
        return new Summary(n, exp, got, LuckMath.overall(spreads), above, below);
    }

    /** Kills come several a tick and a save reads, merges and writes the whole file: one waits at a time. */
    private static void saveAsync() {
        if (!savePending) {
            savePending = true;
            SharedWriter.submit(LuckStore::save);
        }
    }

    private static void save() {
        JsonObject root;
        SharedFile target;
        synchronized (LuckStore.class) {
            if (!savePending) {
                return;
            }
            savePending = false;
            root = toJson();
            target = file;
        }
        SharedRecords.save(target, root);
    }

    /** Waits for every queued write (testkit). */
    public static void drain() {
        SharedWriter.drain(10_000);
    }

    private static JsonObject toJson() {
        JsonObject root = new JsonObject();
        JsonObject ps = new JsonObject();
        for (Map.Entry<String, Bucket> e : PROFILES.entrySet()) {
            JsonObject o = new JsonObject();
            Bucket b = e.getValue();
            b.write(o);
            JsonObject mobs = new JsonObject();
            b.mobs.write(mobs);
            o.add("mobs", mobs);
            o.add("levels", numbers(b.levels));
            JsonObject ms = new JsonObject();
            b.meters.forEach((k, m) -> {
                JsonObject mo = new JsonObject();
                mo.addProperty("item", m.item());
                mo.addProperty("xp", m.xp());
                mo.addProperty("required", m.required());
                ms.add(k, mo);
            });
            o.add("meters", ms);
            ps.add(e.getKey(), o);
        }
        root.add("profiles", ps);
        JsonArray log = new JsonArray();
        for (LogEntry l : LOG) {
            JsonObject o = new JsonObject();
            o.addProperty("atMs", l.atMs());
            o.addProperty("drop", l.drop());
            o.addProperty("amount", l.amount());
            o.addProperty("source", l.source());
            o.addProperty("mf", l.magicFind());
            o.addProperty("profile", l.profile());
            log.add(o);
        }
        root.add("log", log);
        return root;
    }

    private static JsonObject numbers(Map<String, ? extends Number> m) {
        JsonObject o = new JsonObject();
        m.forEach((k, v) -> o.addProperty(k, v));
        return o;
    }

    private static void readLongs(JsonObject parent, String key, Map<String, Long> into) {
        if (parent.has(key) && parent.get(key).isJsonObject()) {
            JsonObject o = parent.getAsJsonObject(key);
            for (String k : o.keySet()) {
                try {
                    into.put(k, o.get(k).getAsLong());
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private static void readDoubles(JsonObject parent, String key, Map<String, Double> into) {
        if (parent.has(key) && parent.get(key).isJsonObject()) {
            JsonObject o = parent.getAsJsonObject(key);
            for (String k : o.keySet()) {
                try {
                    into.put(k, o.get(k).getAsDouble());
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }
}
