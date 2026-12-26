package com.killer560.hub.fliphub;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.fliphub.FlipHub.Side;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * How long a flip is expected to tie its coins up, for both flippers: what the same item took before (remembered across
 * instances), else a prior from the market (Bazaar volume, AH listings seen to leave between scans). Hold Time Scoring
 * turns that into a gate (profit a day of hold, a longest hold) and a rank (profit an hour), and an item that was given
 * up on twice in a day ranks behind the rest for a while.
 *
 * <p>The flippers report in: {@link #started} when coins go out (a BIN bought, a buy order placed), {@link #finished} when
 * they are back (sold), {@link #struggled} for a relist, a cancel, an expiry or an abandoned flip. {@link #verdict} is map
 * lookups only.
 */
public final class FlipSpeed {

    /** {@code ok} false: the flip is not worth its hold ({@code why}). {@code perHour} ranks; {@code struggled} ranks last. */
    public record Verdict(boolean ok, double holdHours, double perHour, boolean struggled, String why) {
    }

    /** One item's history: flips finished, their hours together, the last two struggles, and an open flip's start and name. */
    static final class Stats {
        int n;
        double hours;
        long struggle1;
        long struggle2;
        long startMs;
        long seenMs;
        String name = "";
    }

    private static final Logger LOGGER = ModLog.get("killer560smod-fliphub");
    static final int MAX_ITEMS = 400;
    static final long STRUGGLE_WINDOW_MS = 24 * 3_600_000L;
    static final long STRUGGLE_COOLDOWN_MS = 6 * 3_600_000L;
    static final double STRUGGLE_RANK = 0.25;
    static final double MIN_HOURS = 1 / 60.0;
    static final double MAX_HOURS = 14 * 24.0;
    /** An AH item no scan has seen leave: assumed to take this long until the scans say more. */
    static final double AH_UNKNOWN_HOURS = 24.0;
    private static final int MAX_CHURN_KEYS = 20_000;
    private static final double CHURN_MEMORY_HOURS = 48.0;

    private static final Map<String, Stats>[] HISTORY = sides();
    private static boolean loaded;
    private static boolean loading;
    /** AH BINs seen to leave per item key over {@link #churnHours} of scans. */
    private static volatile Map<String, float[]> churn = Map.of();
    private static volatile double churnHours;

    private FlipSpeed() {
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Stats>[] sides() {
        return new Map[]{new HashMap<String, Stats>(), new HashMap<String, Stats>()};
    }

    // ---- the model (pure)

    /** The hold to expect: the market's {@code priorHours} counted as one more flip beside the {@code n} remembered ones. */
    static double holdHours(double priorHours, int n, double hours) {
        double h = n <= 0 ? priorHours : (priorHours + hours) / (n + 1);
        return Math.max(MIN_HOURS, Math.min(MAX_HOURS, h));
    }

    static boolean inCooldown(long struggle1, long struggle2, long now) {
        return struggle2 > 0 && struggle1 > 0 && struggle2 - struggle1 <= STRUGGLE_WINDOW_MS && now - struggle2 < STRUGGLE_COOLDOWN_MS;
    }

    /**
     * Judges a flip of {@code profit} coins held {@code holdHours}. {@code minPerDay}: it must make that much a day of
     * hold, so the bigger the flip the longer it may sit; {@code maxHoldHours}: never longer than this (0 for either: off).
     */
    static Verdict judge(double profit, double holdHours, boolean struggled, boolean on, long minPerDay, int maxHoldHours) {
        double perHour = profit / Math.max(MIN_HOURS, holdHours);
        String why = null;
        if (on && minPerDay > 0 && perHour * 24 < minPerDay) {
            why = "under Min Profit Per Day for its hold";
        } else if (on && maxHoldHours > 0 && holdHours > maxHoldHours) {
            why = "over Max Hold Time";
        }
        boolean last = on && struggled;
        return new Verdict(why == null, holdHours, last ? perHour * STRUGGLE_RANK : perHour, last, why);
    }

    public static String hoursText(double hours) {
        if (hours < 1) {
            return Math.max(1, Math.round(hours * 60)) + "m";
        }
        return hours < 48 ? String.format(Locale.US, "%.0fh", hours) : String.format(Locale.US, "%.1fd", hours / 24);
    }

    // ---- what the flippers ask

    public static boolean on() {
        return FlipHubConfig.getInstance().isHoldScoring();
    }

    /** The verdict on a flip of {@code key} making {@code profit}, the market saying it takes {@code priorHours}. */
    public static Verdict verdict(Side side, String key, double profit, double priorHours) {
        FlipHubConfig cfg = FlipHubConfig.getInstance();
        Stats s = stats(side, key, false);
        long now = System.currentTimeMillis();
        return judge(profit, s == null ? holdHours(priorHours, 0, 0) : holdHours(priorHours, s.n, s.hours),
                s != null && inCooldown(s.struggle1, s.struggle2, now), cfg.isHoldScoring(), cfg.getMinProfitPerDay(),
                cfg.getMaxHoldHours());
    }

    /** An AH flip's verdict, its prior from the scans. */
    public static Verdict ah(String key, double profit) {
        return verdict(Side.AH, key, profit, ahPriorHours(key));
    }

    /** " ~3h hold, 40,000/h" for a chat line while Hold Time Scoring is on, else "". */
    public static String note(Verdict v) {
        return on() ? String.format(Locale.US, " ~%s hold, %,.0f/h", hoursText(v.holdHours()), v.perHour()) : "";
    }

    /** Hours until a BIN of {@code key} priced under the rest sells, from how often its BINs left between scans. */
    public static double ahPriorHours(String key) {
        float[] c = churn.get(key);
        double seen = churnHours;
        if (c == null || c[0] <= 0 || seen <= 0) {
            return Math.max(AH_UNKNOWN_HOURS, Math.min(MAX_HOURS, seen * 2));
        }
        return Math.max(MIN_HOURS, Math.min(MAX_HOURS, seen / c[0]));
    }

    /** A new AH scan: {@code gone} counts per item the BINs of the last scan that left before their end, {@code hours} apart. */
    public static void ahScan(Map<String, int[]> gone, double hours) {
        if (hours <= 0) {
            return;
        }
        double decay = churnHours + hours > CHURN_MEMORY_HOURS ? 0.5 : 1;
        Map<String, float[]> next = new HashMap<>(churn.size() * 2 + gone.size());
        for (Map.Entry<String, float[]> e : churn.entrySet()) {
            float v = (float) (e.getValue()[0] * decay);
            if (v >= 0.05f) {
                next.put(e.getKey(), new float[]{v});
            }
        }
        for (Map.Entry<String, int[]> e : gone.entrySet()) {
            float[] c = next.get(e.getKey());
            if (c != null) {
                c[0] += e.getValue()[0];
            } else if (next.size() < MAX_CHURN_KEYS) {
                next.put(e.getKey(), new float[]{e.getValue()[0]});
            }
        }
        churn = next;
        churnHours = (churnHours + hours) * decay;
    }

    // ---- what the flippers report

    /** Coins went out for {@code key} (shown as {@code name}): the clock for its hold starts, unless one already runs. */
    public static void started(Side side, String key, String name) {
        Stats s = stats(side, key, true);
        if (s == null) {
            return;
        }
        long now = System.currentTimeMillis();
        s.seenMs = now;
        if (s.startMs <= 0) {
            s.startMs = now;
            s.name = name == null ? "" : name;
            save();
        }
    }

    /** The flip of {@code key} is done (sold, coins back): its hold is remembered. */
    public static void finished(Side side, String key) {
        if (!read()) {
            whenRead(() -> finished(side, key));
            return;
        }
        Stats s = stats(side, key, false);
        if (s == null || s.startMs <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        s.n++;
        s.hours += Math.max(0, now - s.startMs) / 3_600_000.0;
        s.startMs = 0;
        s.seenMs = now;
        save();
    }

    /** {@link #finished} for an AH sale line, which names the item and not its key. True when a running flip matched. */
    public static boolean finishedByName(String name) {
        String key = null;
        synchronized (HISTORY) {
            for (Map.Entry<String, Stats> e : HISTORY[Side.AH.ordinal()].entrySet()) {
                if (e.getValue().startMs > 0 && e.getValue().name.equals(name)) {
                    key = e.getKey();
                    break;
                }
            }
        }
        if (key != null) {
            finished(Side.AH, key);
        }
        return key != null;
    }

    /** {@code key} had to be relisted, canceled, expired or was given up on. Two in a day rank it last for six hours. */
    public static void struggled(Side side, String key) {
        Stats s = stats(side, key, true);
        if (s == null) {
            return;
        }
        s.struggle1 = s.struggle2;
        s.struggle2 = s.seenMs = System.currentTimeMillis();
        save();
    }

    /** Runs {@code r} on the client thread, with the history read first: a report in a game's first seconds needs it. */
    public static void whenRead(Runnable r) {
        read();
        SharedWriter.submit(() -> Minecraft.getInstance().execute(r));
    }

    // ---- the record

    /** Asks for the history once. False until it is read. */
    private static boolean read() {
        synchronized (HISTORY) {
            if (!loaded && !loading) {
                loading = true;
                SharedWriter.submit(FlipSpeed::load);
            }
            return loaded;
        }
    }

    private static Stats stats(Side side, String key, boolean create) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        synchronized (HISTORY) {
            if (!read() && !create) {
                return null;
            }
            Map<String, Stats> m = HISTORY[side.ordinal()];
            Stats s = m.get(key);
            if (s == null && create) {
                if (m.size() >= MAX_ITEMS) {
                    m.entrySet().stream().min((a, b) -> Long.compare(a.getValue().seenMs, b.getValue().seenMs))
                            .ifPresent(old -> m.remove(old.getKey()));
                }
                s = new Stats();
                m.put(key, s);
            }
            return s;
        }
    }

    private static void load() {
        try {
            JsonObject o = SharedRecords.load(SharedRecords.file(RecordCatalog.FLIP_SPEED));
            synchronized (HISTORY) {
                for (Side side : Side.values()) {
                    JsonObject part = o.has(name(side)) && o.get(name(side)).isJsonObject() ? o.getAsJsonObject(name(side)) : null;
                    if (part == null) {
                        continue;
                    }
                    for (Map.Entry<String, JsonElement> e : part.entrySet()) {
                        if (!e.getValue().isJsonObject()) {
                            continue;
                        }
                        JsonObject j = e.getValue().getAsJsonObject();
                        Stats s = HISTORY[side.ordinal()].get(e.getKey());
                        if (s == null) {
                            s = new Stats();
                            HISTORY[side.ordinal()].put(e.getKey(), s);
                        }
                        // An entry this session made before the read gets the disk's history under it: the counter
                        // merge takes the disk as the base, so an entry left at this session's counts would wipe it.
                        s.n += (int) num(j, "n");
                        s.hours += num(j, "h");
                        long[] t = {s.struggle1, s.struggle2, (long) num(j, "s1"), (long) num(j, "s2")};
                        java.util.Arrays.sort(t);
                        s.struggle1 = t[2];
                        s.struggle2 = t[3];
                        if (s.startMs <= 0) {
                            s.startMs = (long) num(j, "start");
                            s.name = j.has("name") ? j.get("name").getAsString() : "";
                        }
                        s.seenMs = Math.max(s.seenMs, (long) num(j, "seen"));
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[Flipper] Couldn't read the flip hold history - starting it empty", e);
        } finally {
            synchronized (HISTORY) {
                loaded = true;
                loading = false;
            }
        }
    }

    private static double num(JsonObject j, String key) {
        return j.has(key) && j.get(key).isJsonPrimitive() ? j.get(key).getAsDouble() : 0;
    }

    private static String name(Side side) {
        return side == Side.AH ? "ah" : "bz";
    }

    /** Written on the shared writer: the merge takes a file lock. The snapshot is taken there too, after a pending
     *  {@link #load}, so a save asked before the history was read carries it. */
    private static void save() {
        SharedWriter.submit(FlipSpeed::write);
    }

    private static void write() {
        JsonObject o = new JsonObject();
        synchronized (HISTORY) {
            for (Side side : Side.values()) {
                JsonObject part = new JsonObject();
                for (Map.Entry<String, Stats> e : HISTORY[side.ordinal()].entrySet()) {
                    Stats s = e.getValue();
                    JsonObject j = new JsonObject();
                    j.addProperty("n", s.n);
                    j.addProperty("h", s.hours);
                    j.addProperty("s1", s.struggle1);
                    j.addProperty("s2", s.struggle2);
                    j.addProperty("start", s.startMs);
                    j.addProperty("seen", s.seenMs);
                    j.addProperty("name", s.name);
                    part.add(e.getKey(), j);
                }
                o.add(name(side), part);
            }
        }
        try {
            SharedRecords.save(SharedRecords.file(RecordCatalog.FLIP_SPEED), o);
        } catch (Exception e) {
            LOGGER.warn("[Flipper] Couldn't save the flip hold history", e);
        }
    }

    /** Testkit: an empty history that reads no file, and no scans seen. */
    public static void resetForTest() {
        synchronized (HISTORY) {
            HISTORY[0].clear();
            HISTORY[1].clear();
            loaded = true;
        }
        churn = Map.of();
        churnHours = 0;
    }

    /** Testkit: {@code key}'s history as if {@code n} flips had taken {@code hours} together. */
    public static void rememberForTest(Side side, String key, int n, double hours) {
        Stats s = stats(side, key, true);
        s.n = n;
        s.hours = hours;
    }

    /** Testkit: whether a flip of {@code key} is running (started, not finished). */
    public static boolean runningForTest(Side side, String key) {
        Stats s = stats(side, key, false);
        return s != null && s.startMs > 0;
    }
}
