package com.killer560.hub.carrytracker;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.gui.profit.ProfitPanels;
import com.killer560.hub.runsummary.RunRecord;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.Alerts;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.TradeChat;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Carry Tracker: the carries (player, runs, floor, payments), the runs counted for them with each run's details, and the coins
 * that moved between you and each player, read from finished trades ({@link TradeChat}) and corrected by hand.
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

    /**
     * One carry. {@code every} 0: they paid up front (the {@code amount}, when one was typed), so nothing falls due. {@code traded}
     * and {@code back} are the coins that moved in trades with the player, {@code byHand} what was corrected on their page.
     */
    public record Carry(String name, int runs, String floor, int minScore, int every, long amount, long addedAtMs,
                        long done, long traded, long byHand, long back) {
        public boolean complete() { return done >= runs; }

        /** What all the runs cost. */
        public long price() { return every > 0 ? runs / every * amount : amount; }

        private long received() { return (every > 0 ? traded : Math.max(amount, traded)) + byHand; }

        /** Coins they have paid you. An amount paid up front is the trade that brought it, so those two are not added up. */
        public long paid() { return Math.max(0L, received()); }

        public long net() { return paid() - back; }

        /** Coins due now: one {@code amount} for every full {@code every} runs done (up to the target), less the net paid. */
        public long owed() {
            return every <= 0 ? 0L : Math.max(0L, Math.min(done, runs) / every * amount - net());
        }

        public String progress() { return done + "/" + runs; }
    }

    /** Coins that moved between you and a player; {@code byHand}: typed on their page. {@code carry} is the carry they count for. */
    public record Coins(long atMs, long carry, long got, long gave, boolean byHand) {
    }

    /** {@link Coins#carry} of a trade with a player who is not on the list; it counts for a carry added within {@link #CLAIM_MS}. */
    public static final long NO_CARRY = -1;
    /** How far apart a trade and what was done by hand for it (adding the carry, Mark Paid) can be. */
    private static final long CLAIM_MS = 60 * 60 * 1000L;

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
    /** The account's file {@link #root} was read from; null before the first read. */
    private static volatile SharedFile file;
    private static volatile boolean warming;
    private static volatile int rev;
    private static volatile int alerts;
    private static volatile String lastAlert = "";

    static {
        // The in-game account switcher: carries are per account, so show the new one's.
        SharedRecords.onAccountChange(() -> {
            TradeChat.flush(); // still the old account's trade
            if (file != null || warming) {
                refresh(null);
            }
        });
    }

    private CarryTracker() {
    }

    public static void register() {
        TradeChat.listen(() -> {
            if (!tracking()) {
                return null;
            }
            SharedFile target = SharedRecords.file(RecordCatalog.CARRY); // of the account that made the trade
            return t -> onTrade(target, t);
        });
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
        News news = new News();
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
                    count(r, c, news);
                } else if (m != null) {
                    news.chat.add("Not counted for " + c.name() + ": " + why + ".");
                }
            }
        }, news::tell);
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
    private static void count(JsonObject r, Carry c, News news) {
        String key = key(c.name());
        obj(r, "counts").addProperty(key, c.done() + 1);
        Carry now = carry(r, key);
        JsonObject saved = obj(r, "carries").getAsJsonObject(key);
        boolean last = !c.complete() && now.complete();
        // "told": the run total they were already called finished at, so a run taken off and added again stays quiet.
        if (last && news.finishedAlert && intOr(saved, "told", 0) != now.runs()) {
            saved.addProperty("told", now.runs());
            news.finished.add(now);
        } else if (now.owed() > 0 && (last || now.done() <= now.runs() && now.done() % now.every() == 0)) {
            news.due.add(now);
        }
        tidy(r, key, news);
    }

    /** Remove When Done: a finished carry with nothing left to collect leaves the list. */
    private static void tidy(JsonObject r, String key, News news) {
        Carry c = carry(r, key);
        if (news.removeWhenDone && c.complete() && c.owed() == 0) {
            drop(r, key);
        }
    }

    /** Coins of a finished trade count for the carry of that player. */
    private static void onTrade(SharedFile target, TradeChat.Trade t) {
        long said = TradeChat.coins(t.got()), gave = TradeChat.coins(t.gave());
        if (said == 0 && gave == 0) {
            return;
        }
        News news = new News();
        update(target, r -> {
            String key = key(t.with());
            Carry c = carry(r, key);
            long marked = openMarks(r, key).stream().mapToLong(e -> e.get("open").getAsLong()).sum();
            long got = said;
            // Chat shortens big sums: one payment, the rest of the price or what is due, to that rounding, is exactly that.
            for (long due : c == null ? new long[]{marked}
                    : new long[]{c.amount(), c.price() - c.traded(), marked, c.owed() + marked}) {
                if (said > 0 && Math.abs(said - due) < TradeChat.rounding(t.got())) {
                    got = due;
                }
            }
            long left = useMarks(r, key, got, true);
            if (c == null) {
                addCoins(r, t.with(), NO_CARRY, t.atMs(), left, gave, false);
                return;
            }
            addCoins(r, c.name(), c.addedAtMs(), t.atMs(), left, gave, false);
            Carry now = carry(r, key);
            if (got > 0) {
                news.chat.add(c.name() + " paid you " + ProfitPanels.coins(got) + "."
                        + (now.owed() > 0 ? " " + ProfitPanels.coins(now.owed()) + " still due." : ""));
            }
            if (gave > 0) {
                news.chat.add("You paid " + c.name() + " back " + ProfitPanels.coins(gave) + ".");
            }
            tidy(r, key, news);
        }, news::tell);
    }

    /** Mark Paid presses of the last hour for this player with coins ("open") that no trade has brought yet, oldest first. */
    private static List<JsonObject> openMarks(JsonObject r, String player) {
        long old = System.currentTimeMillis() - CLAIM_MS;
        return array(r, "coins").asList().stream().map(JsonElement::getAsJsonObject).filter(e -> e.has("open")
                && e.get("t").getAsLong() >= old && player.equalsIgnoreCase(e.get("player").getAsString())).toList();
    }

    /** Takes {@code coins} off the open marks and returns what is left; a mark that a {@code trade} covers is that trade's coins. */
    private static long useMarks(JsonObject r, String player, long coins, boolean trade) {
        for (JsonObject e : openMarks(r, player)) {
            long open = e.get("open").getAsLong(), used = Math.min(coins, open);
            coins -= used;
            if (used < open) {
                e.addProperty("open", open - used);
            } else {
                e.remove("open");
                e.addProperty("byHand", !trade);
            }
        }
        return coins;
    }

    /** Records coins that moved; returns the entry (one of no coins is not kept). */
    private static JsonObject addCoins(JsonObject r, String player, long carry, long atMs, long got, long gave, boolean byHand) {
        long old = System.currentTimeMillis() - CLAIM_MS;
        JsonArray all = array(r, "coins");
        all.asList().removeIf(e -> e.getAsJsonObject().get("carry").getAsLong() == NO_CARRY
                && e.getAsJsonObject().get("t").getAsLong() < old);
        JsonObject e = new JsonObject();
        e.addProperty("t", atMs);
        e.addProperty("player", player);
        e.addProperty("carry", carry);
        e.addProperty("got", got);
        e.addProperty("gave", gave);
        e.addProperty("byHand", byHand);
        if (got != 0 || gave != 0) {
            all.add(e);
        }
        return e;
    }

    /** Adds ({@code by} 1) or takes off (-1) one run by hand; the history says so. */
    public static void adjust(String name, int by, Runnable done) {
        News news = new News();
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
                count(r, c, news);
            } else {
                obj(r, "counts").addProperty(key(name), c.done() - 1);
            }
        }, () -> {
            news.tell();
            if (done != null) {
                done.run();
            }
        });
    }

    /** What a change has to tell you once it is saved, and the switches it was made under. Nothing is ever sent to the players. */
    private static final class News {
        final boolean removeWhenDone = CarryTrackerConfig.getInstance().isRemoveWhenDone();
        final boolean finishedAlert = CarryTrackerConfig.getInstance().isFinishedAlert();
        final List<String> chat = new ArrayList<>();
        /** Carries whose last run just counted, and the others with a payment to collect. */
        final List<Carry> finished = new ArrayList<>(), due = new ArrayList<>();

        /** A chat line each, and one title and sound for everyone in {@link #finished} or {@link #due}. */
        void tell() {
            List<String> alert = new ArrayList<>();
            for (Carry c : finished) {
                alert.add(c.name() + " is finished: " + c.progress() + " runs done."
                        + (c.owed() > 0 ? " They still owe you " + ProfitPanels.coins(c.owed()) + "." : ""));
            }
            for (Carry c : due) {
                alert.add(c.name() + " owes you " + ProfitPanels.coins(c.owed()) + " (" + c.progress() + " runs)");
            }
            chat.addAll(alert);
            chat.forEach(line -> ModChat.send("Carry Tracker", ModChat.text(line)));
            if (alert.isEmpty()) {
                return;
            }
            boolean done = !finished.isEmpty();
            List<Carry> who = done ? finished : due;
            Carry first = who.get(0);
            boolean one = who.size() == 1;
            long owed = who.stream().mapToLong(Carry::owed).sum();
            Alerts.showTitle(done ? "§a" + (one ? first.name() + " is finished" : who.size() + " carries finished")
                            : "§eCollect from " + (one ? first.name() : who.size() + " players"),
                    owed > 0 ? "§7" + ProfitPanels.coins(owed) + (done ? " still due" : " due")
                            : "§7" + (one ? first.progress() + " runs done" : "All runs done"), 0, 40, 10);
            Alerts.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 1.5f);
            alerts++;
            lastAlert = String.join("\n", alert);
        }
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
        if (amount < 0 || every > 0 && amount == 0) {
            return "Fill in both Pay Every and Amount, or leave Pay Every blank if they paid in full.";
        }
        return null;
    }

    /** Adds a carry at 0 runs done; returns why not, or null. {@code done} runs on the client thread once saved. */
    public static String add(String name, int runs, String floor, int minScore, int every, long amount, Runnable done) {
        String n = name == null ? "" : name.trim();
        if (!n.matches("[A-Za-z0-9_]{1,16}")) {
            return "Type the player's name (1 to 16 letters, numbers or _).";
        }
        if (file == null) {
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
                long now = System.currentTimeMillis();
                put(r, n, runs, floor, minScore, every, amount, now);
                // They often pay first: a trade of the last hour is this carry's.
                for (JsonElement e : array(r, "coins")) {
                    JsonObject o = e.getAsJsonObject();
                    if (o.get("carry").getAsLong() == NO_CARRY && o.get("t").getAsLong() >= now - CLAIM_MS
                            && n.equalsIgnoreCase(o.get("player").getAsString())) {
                        o.addProperty("carry", now);
                    }
                }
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

    /** Marks the payment that is due paid ({@code by} 1), or takes one payment off what they have paid (-1). */
    public static void pay(String name, int by, Runnable done) {
        News news = new News();
        update(r -> {
            Carry c = carry(r, key(name));
            if (c != null && c.every() > 0) {
                long coins = Math.min(c.amount(), by > 0 ? c.owed() : c.paid());
                JsonObject e = addCoins(r, c.name(), c.addedAtMs(), System.currentTimeMillis(), by > 0 ? coins : -coins, 0, true);
                if (by > 0) {
                    e.addProperty("open", coins); // the trade that brings them does not count them again
                    tidy(r, key(name), news);
                } else {
                    useMarks(r, key(name), coins, false);
                }
            }
        }, done);
    }

    /** Corrects by hand what they have paid you, or ({@code back}) what you have paid them back. */
    public static void setCoins(String name, boolean back, long coins, Runnable done) {
        update(r -> {
            Carry c = carry(r, key(name));
            if (c != null) {
                addCoins(r, c.name(), c.addedAtMs(), System.currentTimeMillis(), back ? 0 : coins - c.received(),
                        back ? coins - c.back() : 0, true);
                if (!back) {
                    useMarks(r, key(name), Long.MAX_VALUE, false); // the typed total covers them, the next trade is on top of it
                }
            }
        }, done);
    }

    public static void remove(String name, Runnable done) {
        update(r -> drop(r, key(name)), done);
    }

    private static void drop(JsonObject r, String key) {
        Carry c = carry(r, key);
        if (c != null) {
            // An amount paid up front that no trade brought stays in the player's coins too.
            addCoins(r, c.name(), c.addedAtMs(), c.addedAtMs(), c.paid() - c.traded() - c.byHand(), 0, true);
        }
        obj(r, "carries").remove(key);
        obj(r, "counts").remove(key);
    }

    private static void put(JsonObject r, String name, int runs, String floor, int minScore, int every, long amount,
                            long addedAtMs) {
        JsonObject all = obj(r, "carries");
        JsonObject o = all.get(key(name)) instanceof JsonObject old ? old : new JsonObject(); // an edit keeps "told"
        o.addProperty("name", name);
        o.addProperty("runs", runs);
        o.addProperty("floor", floor);
        o.addProperty("minScore", minScore);
        o.addProperty("every", every);
        o.addProperty("amount", amount);
        o.addProperty("added", addedAtMs);
        all.add(key(name), o);
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static Carry carry(JsonObject r, String key) {
        if (!(r.get("carries") instanceof JsonObject all) || !(all.get(key) instanceof JsonObject o)) {
            return null;
        }
        long added = o.get("added").getAsLong(), traded = 0, byHand = 0, back = 0;
        for (Coins m : coinsOf(r, key)) {
            if (m.carry() == added) {
                traded += m.byHand() ? 0 : m.got();
                byHand += m.byHand() ? m.got() : 0;
                back += m.gave();
            }
        }
        return new Carry(o.get("name").getAsString(), o.get("runs").getAsInt(), o.get("floor").getAsString(),
                intOr(o, "minScore", 0), o.get("every").getAsInt(), o.get("amount").getAsLong(), added,
                r.get("counts") instanceof JsonObject m && m.has(key) ? m.get(key).getAsLong() : 0L, traded, byHand, back);
    }

    private static List<Coins> coinsOf(JsonObject r, String name) {
        List<Coins> out = new ArrayList<>();
        JsonArray all = r.get("coins") instanceof JsonArray a ? a : new JsonArray();
        for (int i = all.size() - 1; i >= 0; i--) {
            JsonObject e = all.get(i).getAsJsonObject();
            if (name.equalsIgnoreCase(e.get("player").getAsString())) {
                out.add(new Coins(e.get("t").getAsLong(), e.get("carry").getAsLong(), e.get("got").getAsLong(),
                        e.get("gave").getAsLong(), e.get("byHand").getAsBoolean()));
            }
        }
        return out;
    }

    /** All coins that moved between you and this player, for any carry, newest first. */
    public static synchronized List<Coins> coins(String name) {
        return coinsOf(root, name);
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
        if (file == null && !warming) {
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
        // Payments an older version only counted become the coins they stood for.
        if (r.get("paid") instanceof JsonObject marks) {
            for (String key : marks.keySet()) {
                Carry c = carry(r, key);
                if (c != null) {
                    addCoins(r, c.name(), c.addedAtMs(), c.addedAtMs(), marks.get(key).getAsLong() * c.amount(), 0, true);
                }
            }
            r.remove("paid");
        }
    }

    private static void update(Consumer<JsonObject> change, Runnable done) {
        // Named here: another account may be signed in by the time the writer gets to it.
        update(SharedRecords.file(RecordCatalog.CARRY), change, done);
    }

    /** Runs {@code change} on the writer thread over the account's file, saves (merging with the disk) and keeps the merged copy. */
    private static void update(SharedFile target, Consumer<JsonObject> change, Runnable done) {
        CarryTrackerConfig cfg = CarryTrackerConfig.getInstance();
        SharedWriter.submit(() -> {
            if (file != target) {
                JsonObject disk = SharedRecords.load(target);
                synchronized (CarryTracker.class) {
                    root = disk;
                    file = target;
                }
            }
            List<CarryTrackerConfig.OldClient> old = cfg.takeOldClients();
            JsonObject snap;
            synchronized (CarryTracker.class) {
                migrate(root, old);
                change.accept(root);
                snap = root.deepCopy();
            }
            JsonObject merged = SharedRecords.saveAndReload(target, snap);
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
            file = null;
            warming = false;
        }
        refresh(null);
        SharedWriter.drain(10000);
    }
}
