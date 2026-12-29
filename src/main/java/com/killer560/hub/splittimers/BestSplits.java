package com.killer560.hub.splittimers;

import com.google.gson.JsonObject;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.runsummary.RunHistoryStore;
import com.killer560.hub.runsummary.RunRecord;
import com.killer560.hub.runsummary.RunSummaryConfig;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ConfigJson;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The best run on each floor, split by split, for Split Timers' Best Run Pace: the account's fastest finished S or S+ run
 * ({@link RecordCatalog#BEST_SPLITS}). A run counts only with every split seen and a length Hypixel's own end line bears out.
 */
final class BestSplits {

    /** How far a run's length may be from the whole seconds Hypixel prints for it (real runs are 0 to 1.3 s over). */
    private static final long MAX_OFF_MS = 2000L;

    /** Floor -> when each split of its best run began, in ms after the run's start; the last value is the run's end. */
    private static volatile Map<String, long[]> marks = Map.of();
    /** The signed-in account's record, from the first question on. */
    private static volatile SharedFile file;

    static {
        SharedRecords.onAccountChange(() -> {
            synchronized (BestSplits.class) {
                file = null;
                marks = Map.of();
            }
        });
    }

    private BestSplits() {
    }

    /** The best run on {@code floor}, or null: there is none, or the record is still being read. */
    static long[] of(String floor) {
        if (file == null) {
            SharedFile f = file = SharedRecords.file(RecordCatalog.BEST_SPLITS);
            SharedWriter.submit(() -> {
                Map<String, JsonObject> past = fromHistory();
                if (file == f) keep(f, past); // else they may be the runs of the account switched to
            });
        }
        return floor == null ? null : marks.get(floor);
    }

    /** Keeps a run from {@link #entry} when it is its floor's fastest. */
    static void offer(String floor, JsonObject run) {
        of(floor);
        SharedFile f = file;
        SharedWriter.submit(() -> keep(f, Map.of(floor, run)));
    }

    /**
     * A finished run as it is kept, or null when it cannot be placed: a split missing or out of order, or a length far from
     * {@code hypixelTime} ("4m 38s").
     */
    static JsonObject entry(String floor, JsonObject splits, String hypixelTime, long endedAt) {
        JsonObject run = new JsonObject();
        run.add("splits", splits);
        long[] m = marksOf(floor, run);
        if (m == null || Math.abs(m[m.length - 1] - millis(hypixelTime)) > MAX_OFF_MS) return null;
        run.addProperty("ms", m[m.length - 1]);
        run.addProperty("at", endedAt);
        return run;
    }

    /** On the writer thread: adds the runs that beat what {@code f} holds, then shows its runs to the HUD. */
    private static void keep(SharedFile f, Map<String, JsonObject> runs) {
        JsonObject root = SharedRecords.load(f);
        Map<String, JsonObject> faster = new HashMap<>(runs);
        faster.entrySet().removeIf(e -> root.has(e.getKey()) && ms(ConfigJson.getObject(root, e.getKey())) <= ms(e.getValue()));
        JsonObject now = faster.isEmpty() ? root : SharedRecords.update(f, root, d -> faster.forEach(d::add));
        Map<String, long[]> found = new HashMap<>();
        for (String floor : now.keySet()) {
            long[] m = marksOf(floor, ConfigJson.getObject(now, floor));
            if (m != null) found.put(floor, m);
        }
        synchronized (BestSplits.class) {
            if (file == f) marks = Map.copyOf(found);
        }
    }

    /** The fastest run of each floor that Run History holds, so the first pace needs no new run. */
    private static Map<String, JsonObject> fromHistory() {
        Map<String, JsonObject> best = new HashMap<>();
        if (!Modules.installed("runsummary")) return best;
        for (RunRecord r : RunHistoryStore.runs()) {
            if (!r.countsForPb(RunSummaryConfig.PB_MIN_S)) continue;
            JsonObject splits = new JsonObject();
            r.splits().forEach(s -> splits.addProperty(s.name(), s.ms()));
            JsonObject run = entry(r.floor(), splits, r.hypixelTime(), r.endedAtMs());
            if (run != null) best.merge(r.floor(), run, (a, b) -> ms(a) <= ms(b) ? a : b);
        }
        return best;
    }

    private static long ms(JsonObject run) { return ConfigJson.getLong(run, "ms", Long.MAX_VALUE); }

    /** When each split of a kept run began, or null when its splits are not exactly this floor's. */
    private static long[] marksOf(String floor, JsonObject run) {
        List<String> names = SplitTimersFeature.splitNames(floor);
        JsonObject splits = ConfigJson.getObject(run, "splits");
        if (names.isEmpty() || splits == null || !names.equals(List.copyOf(splits.keySet()))) return null;
        long[] m = new long[names.size() + 1];
        for (int i = 0; i < names.size(); i++) {
            long ms = ConfigJson.getLong(splits, names.get(i), 0L);
            if (ms <= 0L) return null;
            m[i + 1] = m[i] + ms;
        }
        return m;
    }

    /** "1h 4m 38s" in ms; no time at all is ages away from every run. */
    private static long millis(String time) {
        long ms = 0L;
        try {
            for (String part : time.trim().split(" +")) {
                int unit = part.length() - 1;
                ms += Long.parseLong(part.substring(0, unit)) * switch (part.charAt(unit)) {
                    case 'h' -> 3_600_000L;
                    case 'm' -> 60_000L;
                    default -> 1000L;
                };
            }
            return ms;
        } catch (RuntimeException e) {
            return Long.MIN_VALUE / 2;
        }
    }
}
