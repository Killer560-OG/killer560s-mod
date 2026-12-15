package com.killer560.hub.carrytracker;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.gui.profit.ProfitPanels;
import com.killer560.hub.runsummary.RunRecord;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.Alerts;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Carry Tracker: the carries (player, runs, floor, payments), the runs counted for them and each counted run's details.
 * All are RECORDS ({@link RecordCatalog#CARRY}); disk work and every change run on {@link SharedWriter}, readers see the
 * in-memory copy (empty until {@link #warm} has loaded the file). Nothing is ever sent to the carried player.
 */
public final class CarryTracker {

    public static final int MAX_CARRIES = 12;
    public static final int MAX_RUNS = 500;
    public static final long MAX_AMOUNT = 1_000_000_000_000L;
    /** A carry that counts a finished run on any floor (what every carry did before floors). */
    public static final String ANY = "Any";
    public static final List<String> FLOORS = List.of("F1", "F2", "F3", "F4", "F5", "F6", "F7",
            "M1", "M2", "M3", "M4", "M5", "M6", "M7", "E", ANY);

    /** The required scores offered: S (the default), S+ and any completed run. */
    public static final List<Integer> SCORES = List.of(270, 300, 0);

    public static String scoreName(int minScore) {
        return minScore == 270 ? "S 270+" : minScore == 300 ? "S+ 300+" : "Any Score";
    }

    public static String floorName(String floor) {
        return "E".equals(floor) ? "Entrance" : ANY.equals(floor) ? "Any Floor" : floor;
    }

    /** One carry. {@code every} 0 = no payments; {@code paid} is how many payments have been marked paid. */
    public record Carry(String name, int runs, String floor, int minScore, int every, long amount, long addedAtMs,
                        long done, long paid) {
        public boolean complete() { return done >= runs; }

        /** Coins due now: one {@code amount} for every full {@code every} runs done (up to the target), less those paid. */
        public long owed() {
            return every <= 0 ? 0L : Math.max(0L, Math.min(done, runs) / every - paid) * amount;
        }

        public String progress() { return done + "/" + runs; }
    }

    /**
     * One run in a carry's history. {@code why} is why it did not count (empty: it did), {@code manual} 1 / -1 for a run
     * added / taken off by hand. Numbers are -1 and texts empty when not known.
     */
    public record Entry(long endedAtMs, String floor, long totalMs, int score, String rank, int teamDeaths,
                        int playerDeaths, int playerSecrets, int secrets, int crypts, int puzzlesFailed, String playerClass,
                        String why, int manual) {
        public boolean counted() { return why.isEmpty() && manual >= 0; }
    }

    private static JsonObject root = new JsonObject();
    private static volatile boolean loaded;
    private static volatile boolean warming;
    private static volatile int rev;
    private static volatile int alerts;
    private static volatile String lastAlert = "";

    private CarryTracker() {
    }

    /** Whether finished runs need recording for the tracker (RunSummaryFeature tracks runs for it even when it is off). */
    public static boolean tracking() {
        return CarryTrackerConfig.getInstance().isEnabled();
    }

    /** Changes so far (the HUD and the menu rebuild when it moves). */
    public static int rev() { return rev; }

    /** Called by RunSummaryFeature when a run has finished. */
    public static void onRun(RunRecord r) {
        if (!tracking()) {
            return;
        }
        JsonObject run = new JsonObject();
        run.addProperty("endedAtMs", r.endedAtMs());
        run.addProperty("floor", r.floor() == null ? "" : r.floor().toUpperCase(Locale.ROOT));
        run.addProperty("totalMs", r.totalMs());
        run.addProperty("score", r.effectiveScore());
        // Only a cleared floor prints the "Defeated ... in ..." line.
        run.addProperty("completed", r.hypixelTime() != null);
        String rank = r.hypixelScore() >= 0 ? r.hypixelRank() : r.estimatedRank();
        run.addProperty("rank", rank == null ? "" : rank);
        run.addProperty("deaths", r.deaths());
        run.addProperty("secrets", r.secretsFound());
        run.addProperty("crypts", r.crypts());
        run.addProperty("puzzlesFailed", r.puzzlesFailed());
        record(run, r.party());
    }

    /**
     * Counts one run for every carry it satisfies. A carry it does not (wrong floor, failed, score too low, player not in
     * it) gets it in its history as not counted, with why; a finished carry, or an absent player on another floor, gets nothing.
     */
    private static void record(JsonObject run, List<RunRecord.PartyMember> party) {
        boolean removeWhenDone = CarryTrackerConfig.getInstance().isRemoveWhenDone();
        List<Runnable> after = new ArrayList<>();
        update(r -> {
            String floor = run.get("floor").getAsString();
            for (Carry c : carriesOf(r)) {
                RunRecord.PartyMember m = party.stream().filter(p -> c.name().equalsIgnoreCase(p.name())).findFirst().orElse(null);
                boolean onFloor = ANY.equals(c.floor()) || c.floor().equals(floor);
                if (m == null && (!onFloor || c.complete())) {
                    continue;
                }
                String why = m == null ? "not in the run" : notCounted(c, run, onFloor);
                if (!why.isEmpty() && c.complete()) {
                    continue;
                }
                JsonObject e = run.deepCopy();
                e.remove("completed");
                e.addProperty("player", c.name());
                e.addProperty("why", why);
                if (m != null) {
                    e.addProperty("playerDeaths", m.deaths());
                    e.addProperty("playerSecrets", m.secrets());
                    e.addProperty("class", m.dungeonClass() == null ? "" : m.dungeonClass());
                }
                array(r, "log").add(e);
                if (why.isEmpty()) {
                    count(r, c, after, removeWhenDone);
                } else if (m != null) {
                    after.add(() -> ModChat.send("Carry Tracker", ModChat.text("Not counted for " + c.name() + ": " + why + ".")));
                }
            }
        }, () -> after.forEach(Runnable::run));
    }

    /** Why a run {@code c}'s player was in does not count, or empty when it does. */
    private static String notCounted(Carry c, JsonObject run, boolean onFloor) {
        if (!onFloor) {
            return "wrong floor (" + floorName(run.get("floor").getAsString()) + ")";
        }
        if (!run.get("completed").getAsBoolean()) {
            return "failed run";
        }
        int score = run.get("score").getAsInt();
        if (score >= c.minScore()) {
            return "";
        }
        return (score < 0 ? "score unknown" : "score " + score) + ", needs " + c.minScore();
    }

    /** One more run for {@code c}, with the alerts and Remove When Done that follow. */
    private static void count(JsonObject r, Carry c, List<Runnable> after, boolean removeWhenDone) {
        String key = key(c.name());
        obj(r, "counts").addProperty(key, c.done() + 1);
        Carry now = carry(r, key);
        boolean finished = !c.complete() && now.complete();
        if (finished || now.every() > 0 && now.done() <= now.runs() && now.done() % now.every() == 0) {
            after.add(() -> alert(now, finished));
        }
        if (finished && removeWhenDone && now.owed() == 0) {
            drop(r, key);
        }
    }

    /** Adds ({@code by} 1) or takes off (-1) one run by hand; the history says so. */
    public static void adjust(String name, int by, Runnable done) {
        boolean removeWhenDone = CarryTrackerConfig.getInstance().isRemoveWhenDone();
        List<Runnable> after = new ArrayList<>();
        update(r -> {
            Carry c = carry(r, key(name));
            if (c == null || by < 0 && c.done() == 0) {
                return;
            }
            JsonObject e = new JsonObject();
            e.addProperty("endedAtMs", System.currentTimeMillis());
            e.addProperty("player", c.name());
            e.addProperty("floor", c.floor());
            e.addProperty("totalMs", 0);
            e.addProperty("score", -1);
            e.addProperty("why", "");
            e.addProperty("manual", by > 0 ? 1 : -1);
            array(r, "log").add(e);
            if (by > 0) {
                count(r, c, after, removeWhenDone);
            } else {
                obj(r, "counts").addProperty(key(name), c.done() - 1);
            }
        }, () -> {
            after.forEach(Runnable::run);
            if (done != null) {
                done.run();
            }
        });
    }

    /** A title, a sound and one chat line, to the player only: stop carrying, and/or the payment to collect. */
    private static void alert(Carry c, boolean finished) {
        List<String> parts = new ArrayList<>();
        if (finished) {
            parts.add("Stop carrying " + c.name() + ": " + c.runs() + "/" + c.runs() + " runs done");
        }
        if (c.owed() > 0) {
            parts.add(c.name() + " owes you " + ProfitPanels.coins(c.owed()) + " (" + c.progress() + " runs)");
        }
        if (parts.isEmpty()) {
            return;
        }
        String line = String.join(". ", parts);
        Alerts.showTitle(finished ? "§aStop carrying " + c.name() : "§eCollect from " + c.name(),
                c.owed() > 0 ? "§7" + ProfitPanels.coins(c.owed()) + " due" : "§7" + c.progress() + " runs done", 0, 40, 10);
        Alerts.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 1.5f);
        ModChat.send("Carry Tracker", ModChat.text(line));
        alerts++;
        lastAlert = line;
    }

    /** Why {@link #add} or {@link #edit} would refuse these numbers, or null. */
    private static String problem(int runs, String floor, int every, long amount) {
        if (runs < 1 || runs > MAX_RUNS) {
            return "Runs must be 1 to " + MAX_RUNS + ".";
        }
        if (!FLOORS.contains(floor)) {
            return "Unknown floor.";
        }
        if (every < 0 || every > runs) {
            return "Pay Every must be empty or 1 to the number of runs.";
        }
        if (amount < 0 || (every > 0) != (amount > 0)) {
            return "Set both Pay Every and Amount, or neither.";
        }
        return null;
    }

    /** Adds a carry at 0 runs done; returns why not, or null. {@code done} runs on the client thread once saved. */
    public static String add(String name, int runs, String floor, int minScore, int every, long amount, Runnable done) {
        String n = name == null ? "" : name.trim();
        if (!n.matches("[A-Za-z0-9_]{1,16}")) {
            return "Type the player's name (1 to 16 letters, numbers or _).";
        }
        if (!loaded) {
            warm(null);
            return "Still loading, press Add again.";
        }
        String bad = problem(runs, floor, every, amount);
        if (bad != null) {
            return bad;
        }
        List<Carry> all = carries();
        if (all.stream().anyMatch(c -> c.name().equalsIgnoreCase(n))) {
            return n + " is already on the list; click them to edit.";
        }
        String full = "The list is full (" + MAX_CARRIES + ").";
        if (all.size() >= MAX_CARRIES) {
            return full;
        }
        update(r -> {
            if (carry(r, key(n)) == null && (!(r.get("carries") instanceof JsonObject o) || o.size() < MAX_CARRIES)) {
                put(r, n, runs, floor, minScore, every, amount, System.currentTimeMillis());
            }
        }, done);
        return null;
    }

    /** Changes a carry, keeping its runs done, payments and history; returns why not, or null. */
    public static String edit(String name, int runs, String floor, int minScore, int every, long amount, Runnable done) {
        String bad = problem(runs, floor, every, amount);
        if (bad != null) {
            return bad;
        }
        update(r -> {
            Carry c = carry(r, key(name));
            if (c != null) {
                put(r, c.name(), runs, floor, minScore, every, amount, c.addedAtMs());
            }
        }, done);
        return null;
    }

    /** Marks one payment paid ({@code by} 1) or takes that back (-1). */
    public static void pay(String name, int by, Runnable done) {
        update(r -> {
            Carry c = carry(r, key(name));
            if (c != null) {
                obj(r, "paid").addProperty(key(name), Math.max(0L, c.paid() + by));
            }
        }, done);
    }

    public static void remove(String name, Runnable done) {
        update(r -> drop(r, key(name)), done);
    }

    private static void drop(JsonObject r, String key) {
        obj(r, "carries").remove(key);
        obj(r, "counts").remove(key);
        obj(r, "paid").remove(key);
    }

    private static void put(JsonObject r, String name, int runs, String floor, int minScore, int every, long amount,
                            long addedAtMs) {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("runs", runs);
        o.addProperty("floor", floor);
        o.addProperty("minScore", minScore);
        o.addProperty("every", every);
        o.addProperty("amount", amount);
        o.addProperty("added", addedAtMs);
        obj(r, "carries").add(key(name), o);
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static Carry carry(JsonObject r, String key) {
        if (!(r.get("carries") instanceof JsonObject all) || !(all.get(key) instanceof JsonObject o)) {
            return null;
        }
        return new Carry(o.get("name").getAsString(), o.get("runs").getAsInt(), o.get("floor").getAsString(),
                intOr(o, "minScore", 0), o.get("every").getAsInt(), o.get("amount").getAsLong(), o.get("added").getAsLong(),
                number(r, "counts", key), number(r, "paid", key));
    }

    private static long number(JsonObject r, String map, String key) {
        return r.get(map) instanceof JsonObject m && m.has(key) ? m.get(key).getAsLong() : 0L;
    }

    /** The carries, oldest first. */
    public static synchronized List<Carry> carries() {
        return carriesOf(root);
    }

    private static List<Carry> carriesOf(JsonObject r) {
        List<Carry> out = new ArrayList<>();
        if (r.get("carries") instanceof JsonObject all) {
            for (String key : all.keySet()) {
                out.add(carry(r, key));
            }
        }
        out.sort(Comparator.comparingLong(Carry::addedAtMs).thenComparing(Carry::name));
        return out;
    }

    /** One carry's runs, counted or not, newest first. */
    public static synchronized List<Entry> history(Carry c) {
        List<Entry> out = new ArrayList<>();
        JsonArray log = root.get("log") instanceof JsonArray a ? a : new JsonArray();
        for (int i = log.size() - 1; i >= 0; i--) {
            JsonObject e = log.get(i).getAsJsonObject();
            long at = e.get("endedAtMs").getAsLong();
            if (at >= c.addedAtMs() && c.name().equalsIgnoreCase(e.get("player").getAsString())) {
                out.add(new Entry(at, e.get("floor").getAsString(), e.get("totalMs").getAsLong(),
                        intOr(e, "score", -1), textOf(e, "rank"), intOr(e, "deaths", -1), intOr(e, "playerDeaths", -1),
                        intOr(e, "playerSecrets", -1), intOr(e, "secrets", -1), intOr(e, "crypts", -1),
                        intOr(e, "puzzlesFailed", -1), textOf(e, "class"), textOf(e, "why"), intOr(e, "manual", 0)));
            }
        }
        return out;
    }

    private static int intOr(JsonObject e, String k, int none) { return e.has(k) ? e.get(k).getAsInt() : none; }

    private static String textOf(JsonObject e, String k) { return e.has(k) ? e.get(k).getAsString() : ""; }

    /** Loads the records once on the writer thread (a no-op afterwards), then runs {@code done} on the client thread. */
    public static void warm(Runnable done) {
        if (!loaded && !warming) {
            warming = true;
            refresh(done);
        }
    }

    /** Re-reads the file (another instance may have written it), then runs {@code done} on the client thread. */
    public static void refresh(Runnable done) {
        update(r -> { }, done);
    }

    /** Clients an older version kept in the settings file, moved into the records once (floor: any). */
    private static void migrate(JsonObject r, List<CarryTrackerConfig.OldClient> old) {
        for (CarryTrackerConfig.OldClient c : old) {
            String key = key(c.name());
            if (!obj(r, "migrated").has(key) && carry(r, key) == null) {
                put(r, c.name(), c.runs(), ANY, 0, 0, 0L, 0L);
            }
            obj(r, "migrated").addProperty(key, true);
        }
    }

    /** Runs {@code change} on the writer thread over the loaded file, saves (merging with the disk) and keeps the merged copy. */
    private static void update(Consumer<JsonObject> change, Runnable done) {
        CarryTrackerConfig cfg = CarryTrackerConfig.getInstance();
        SharedWriter.submit(() -> {
            var file = SharedRecords.file(RecordCatalog.CARRY);
            if (!loaded) {
                JsonObject disk = SharedRecords.load(file);
                synchronized (CarryTracker.class) {
                    root = disk;
                    loaded = true;
                }
            }
            List<CarryTrackerConfig.OldClient> old = cfg.takeOldClients();
            JsonObject snap;
            synchronized (CarryTracker.class) {
                migrate(root, old);
                change.accept(root);
                snap = root.deepCopy();
            }
            JsonObject merged = SharedRecords.save(file, snap);
            synchronized (CarryTracker.class) {
                root = merged;
            }
            if (!old.isEmpty()) {
                cfg.save();
            }
            rev++;
            if (done != null) {
                Minecraft.getInstance().execute(done);
            }
        });
    }

    private static JsonObject obj(JsonObject r, String key) {
        if (!(r.get(key) instanceof JsonObject)) {
            r.add(key, new JsonObject());
        }
        return r.getAsJsonObject(key);
    }

    private static JsonArray array(JsonObject r, String key) {
        if (!(r.get(key) instanceof JsonArray)) {
            r.add(key, new JsonArray());
        }
        return r.getAsJsonArray(key);
    }

    static void recordForTest(String floor, long totalMs, int score, List<String> party, boolean completed) {
        JsonObject run = new JsonObject();
        run.addProperty("endedAtMs", System.currentTimeMillis());
        run.addProperty("floor", floor);
        run.addProperty("totalMs", totalMs);
        run.addProperty("score", score);
        run.addProperty("completed", completed);
        record(run, party.stream().map(n -> new RunRecord.PartyMember(null, n, null, -1, -1, -1, -1, -1)).toList());
    }

    static int alertsForTest() { return alerts; }

    static String lastAlertForTest() { return lastAlert; }

    static void drainForTest() { SharedWriter.drain(10000); }

    /** Forgets the in-memory copy and loads the file again (what a restart does). */
    static void reloadForTest() {
        SharedWriter.drain(10000);
        synchronized (CarryTracker.class) {
            root = new JsonObject();
            loaded = false;
            warming = false;
        }
        refresh(null);
        SharedWriter.drain(10000);
    }
}
