package com.killer560.hub.runsummary;

import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.shared.SharedRecords;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The persisted run history, in the shared store. Newest run first, trimmed to {@link RunSummaryConfig#getMaxRuns()} on
 * every add and again on load. Personal bests are DERIVED from the stored runs (fastest {@code totalMs}, highest score,
 * per floor key), so lowering the keep-count or deleting the file never leaves a "best" the file cannot back up. Writes go
 * through a tmp file + atomic move on a daemon thread.
 */
public final class RunHistoryStore {

    private static final Logger LOGGER = ModLog.get("killer560smod-runsummary");

    /** The shared store holds the history now (SharedRecords). */
    /** The shared file the history was loaded from (the account signed in then). */
    private static SharedFile file;

    static {
        // The in-game account switcher: the new account's runs are read on WRITER, after this account's queued writes.
        SharedRecords.onAccountChange(() -> {
            synchronized (RunHistoryStore.class) {
                if (RunHistoryStore.loaded || RunHistoryStore.loading) {
                    RunHistoryStore.RUNS.clear();
                    RunHistoryStore.loaded = false;
                    RunHistoryStore.loading = false;
                    RunHistoryStore.generation++;
                    requestLoad();
                }
            }
        });
    }

    /** The shared file, for the testkit (it writes fixture histories here). */
    public static Path pathForTest() { return SharedRecords.pathOf(RecordCatalog.RUN_HISTORY); }

    private static final int FILE_VERSION = 1;
    /** Hard ceiling regardless of the configured keep-count, so a hand-edited config can't grow the file forever. */
    public static final int HARD_MAX = 500;

    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-runhistory-writer");
        t.setDaemon(true);
        return t;
    });

    private static final List<RunRecord> RUNS = new ArrayList<>();
    private static boolean loaded = false;
    private static boolean loading;
    /** Bumped by an account switch, so a read for the old account never lands. */
    private static int generation;

    /** What a freshly finished run beat, if anything. */
    public record BestFlags(boolean time, boolean score) {
        public boolean any() { return time || score; }
    }

    private RunHistoryStore() {
    }

    /** Reads the history now, on the caller's thread (it can wait seconds on another instance's file lock). */
    public static synchronized void load() {
        SharedFile f = SharedRecords.file(RecordCatalog.RUN_HISTORY);
        adopt(f, read(f));
    }

    /** Starts a read on WRITER if none is loaded or on its way; readers see what is in memory meanwhile. Holds the class lock. */
    private static void requestLoad() {
        if (loaded || loading) {
            return;
        }
        loading = true;
        int g = generation;
        WRITER.submit(() -> {
            SharedFile f = SharedRecords.file(RecordCatalog.RUN_HISTORY);
            List<RunRecord> runs = read(f);
            synchronized (RunHistoryStore.class) {
                if (g == generation && !loaded) {
                    adopt(f, runs);
                }
            }
        });
    }

    /** For a background thread that needs the whole history now (never the client thread): reads it first if needed. */
    public static List<RunRecord> runsLoaded() {
        int g;
        synchronized (RunHistoryStore.class) {
            if (loaded) {
                return List.copyOf(RUNS);
            }
            g = generation;
        }
        SharedFile f = SharedRecords.file(RecordCatalog.RUN_HISTORY);
        List<RunRecord> runs = read(f);
        synchronized (RunHistoryStore.class) {
            if (g != generation) {
                return runs;
            }
            if (!loaded) {
                adopt(f, runs);
            }
            return List.copyOf(RUNS);
        }
    }

    /** Starts the read early (world join), so the menu and HUDs find the history loaded. */
    public static synchronized void prefetch() {
        requestLoad();
    }

    /** This account's runs from every instance (the old per-instance file is folded in); empty when unreadable. */
    private static List<RunRecord> read(SharedFile f) {
        try {
            List<RunRecord> out = new ArrayList<>();
            JsonArray runs = ConfigJson.getArray(SharedRecords.load(f), "runs");
            if (runs != null) {
                for (JsonElement element : runs) {
                    RunRecord record = RunRecord.fromJson(element);
                    if (record != null) {
                        out.add(record);
                    }
                }
            }
            return out;
        } catch (Exception e) {
            // An unreadable shared file is copied aside by SharedFile before anything replaces it.
            LOGGER.warn("[RunSummary] Could not read the run history - starting a fresh one", e);
            return List.of();
        }
    }

    private static void adopt(SharedFile f, List<RunRecord> runs) {
        file = f;
        RUNS.clear();
        RUNS.addAll(runs);
        loaded = true;
        loading = false;
        trim();
        if (repairBogusBests()) {
            saveAsync();
        }
        LOGGER.info("[RunSummary] Loaded {} run(s) from {}", RUNS.size(), f.path());
    }

    private static int pbMin() { return RunSummaryConfig.getInstance().getPbMinScore(); }

    /**
     * Self-repair: clears the stored "*PB*" marks on any run that was never completed or scored below S (270). The runs stay;
     * bests derive from {@link RunRecord#countsForPb}. Idempotent, so it runs on every load.
     *
     * @return true when something was cleared and the file needs rewriting
     */
    static boolean repairBogusBests() {
        boolean changed = false;
        for (int i = 0; i < RUNS.size(); i++) {
            RunRecord r = RUNS.get(i);
            if ((r.bestTime() || r.bestScore()) && !r.countsForPb(RunSummaryConfig.PB_MIN_S)) {
                RUNS.set(i, new RunRecord(r.startedAtMs(), r.endedAtMs(), r.floor(), r.masterMode(), r.totalMs(),
                        r.hypixelTime(), r.hypixelNewRecord(), r.splits(), r.devices(), r.secretsFound(),
                        r.totalSecrets(), r.crypts(), r.deaths(), r.puzzlesFailed(), r.puzzleCount(),
                        r.estimatedScore(), r.estimatedRank(), r.hypixelScore(), r.hypixelRank(), r.dungeonClass(),
                        r.partySize(), r.chestProfit(), r.chestCount(), false, false, r.party(), r.map(), r.share()));
                LOGGER.info("[RunSummary] Cleared a personal-best mark from an unfinished or sub-S run ({} {})",
                        r.floorLabel(), RunRecord.formatTime(r.totalMs()));
                changed = true;
            }
        }
        return changed;
    }

    /** Test hook: replaces the in-memory history without touching disk, then runs the repair. */
    public static synchronized boolean setRunsForTest(List<RunRecord> runs) {
        RUNS.clear();
        RUNS.addAll(runs);
        loaded = true;
        boolean changed = repairBogusBests();
        return changed;
    }

    private static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    /** Stores one finished run, newest first, and returns what it beat. Bests are read before insertion so a run never beats itself. */
    public static synchronized BestFlags add(RunRecord record) {
        ensureLoaded();
        if (record == null) return new BestFlags(false, false);
        String key = floorKey(record);
        long previousBestTime = bestTimeMs(key);
        int previousBestScore = bestScore(key);
        // Only a completed run at or above the minimum score can be a personal best at all.
        boolean eligible = record.countsForPb(pbMin());
        boolean beatTime = eligible && record.totalMs() > 0
                && (previousBestTime <= 0 || record.totalMs() < previousBestTime);
        boolean beatScore = eligible && record.hypixelScore() >= 0
                && (previousBestScore < 0 || record.hypixelScore() > previousBestScore);
        RunRecord stored = new RunRecord(record.startedAtMs(), record.endedAtMs(), record.floor(),
                record.masterMode(), record.totalMs(), record.hypixelTime(), record.hypixelNewRecord(),
                record.splits(), record.devices(), record.secretsFound(), record.totalSecrets(), record.crypts(),
                record.deaths(), record.puzzlesFailed(), record.puzzleCount(), record.estimatedScore(),
                record.estimatedRank(), record.hypixelScore(), record.hypixelRank(), record.dungeonClass(),
                record.partySize(), record.chestProfit(), record.chestCount(), beatTime, beatScore,
                record.party(), record.map(), record.share());
        RUNS.add(0, stored);
        trim();
        LOGGER.info("[RunSummary] Stored run: {} in {} score {} ({}){}", stored.floorLabel(),
                RunRecord.formatTime(stored.totalMs()), stored.effectiveScore(), stored.effectiveRank(),
                beatTime || beatScore ? " - NEW PB (" + (beatTime ? "time" : "") + (beatTime && beatScore ? "+" : "")
                        + (beatScore ? "score" : "") + ")" : "");
        saveAsync();
        return new BestFlags(beatTime, beatScore);
    }

    /** Newest first. */
    public static synchronized List<RunRecord> runs() {
        requestLoad();
        return List.copyOf(RUNS);
    }

    public static synchronized RunRecord latest() {
        requestLoad();
        return RUNS.isEmpty() ? null : RUNS.get(0);
    }

    public static synchronized int size() {
        requestLoad();
        return RUNS.size();
    }

    /** Wipes the history file and the in-memory list ("Clear History" in the tab). */
    public static synchronized void clear() {
        ensureLoaded();
        RUNS.clear();
        LOGGER.info("[RunSummary] Run history cleared by the user");
        saveAsync();
    }

    /** The floor a run is ranked against - Master and normal floors are separate bests. */
    public static String floorKey(RunRecord record) {
        return record == null || record.floor() == null || record.floor().isBlank() ? "Unknown" : record.floor();
    }

    /** Fastest stored {@code totalMs} for a floor key, or -1 when nothing is stored for it. */
    public static synchronized long bestTimeMs(String floorKey) {
        requestLoad();
        long best = -1L;
        for (RunRecord r : RUNS) {
            if (floorKey(r).equals(floorKey) && r.countsForPb(pbMin()) && r.totalMs() > 0 && (best < 0 || r.totalMs() < best)) {
                best = r.totalMs();
            }
        }
        return best;
    }

    /** Highest stored score for a floor key (Hypixel's when known, otherwise the estimate), or -1. */
    public static synchronized int bestScore(String floorKey) {
        requestLoad();
        int best = -1;
        for (RunRecord r : RUNS) {
            if (floorKey(r).equals(floorKey) && r.countsForPb(pbMin()) && r.hypixelScore() > best) {
                best = r.hypixelScore();
            }
        }
        return best;
    }

    /** Per-floor bests for the tab's summary line, newest floors in insertion order. */
    public static synchronized Map<String, long[]> bestsByFloor() {
        requestLoad();
        Map<String, long[]> out = new LinkedHashMap<>();
        for (RunRecord r : RUNS) {
            if (!r.countsForPb(pbMin())) continue;
            String key = floorKey(r);
            long[] entry = out.computeIfAbsent(key, k -> new long[]{-1L, -1L});
            if (r.totalMs() > 0 && (entry[0] < 0 || r.totalMs() < entry[0])) {
                entry[0] = r.totalMs();
            }
            if (r.hypixelScore() > entry[1]) {
                entry[1] = r.hypixelScore();
            }
        }
        return out;
    }

    private static void trim() {
        int max = Math.min(HARD_MAX, Math.max(1, RunSummaryConfig.getInstance().getMaxRuns()));
        while (RUNS.size() > max) {
            RUNS.remove(RUNS.size() - 1);
        }
    }

    /** Called by the tab when the keep-count is lowered, so the file shrinks right away. */
    public static synchronized void applyMaxRuns() {
        ensureLoaded();
        int before = RUNS.size();
        trim();
        if (RUNS.size() != before) {
            saveAsync();
        }
    }

    private static void saveAsync() {
        // Callers hold the class lock. Only the list is copied here (records are immutable); building and printing the JSON happens on the writer thread.
        List<RunRecord> snapshot = List.copyOf(RUNS);
        SharedFile target = file != null ? file : SharedRecords.file(RecordCatalog.RUN_HISTORY);
        WRITER.submit(() -> {
            try {
                JsonObject root = new JsonObject();
                root.addProperty("version", FILE_VERSION);
                JsonArray array = new JsonArray();
                for (RunRecord r : snapshot) {
                    array.add(r.toJson());
                }
                root.add("runs", array);
                // Merged onto the shared file, so another instance's runs since are kept.
                SharedRecords.save(target, root);
            } catch (Exception e) {
                LOGGER.warn("[RunSummary] Failed to write the run history", e);
            }
        });
    }
}
