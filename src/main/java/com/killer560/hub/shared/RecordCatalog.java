package com.killer560.hub.shared;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * Every per-player RECORD the mod keeps (profit, run history, stats), as opposed to a setting. Records live in the
 * shared store; settings stay per instance and in profiles.
 *
 * <p>GLOBAL records carry their account inside each entry or are game facts, so all accounts share one file. ACCOUNT
 * records are one player's own and live in {@code accounts/<uuid>/}.
 *
 * <p>Not here: downloaded caches (Party Finder stats, auction history), the sim's map history, the shelved mining profit file.
 */
public final class RecordCatalog {

    private RecordCatalog() {
    }

    public enum Scope { GLOBAL, ACCOUNT }

    /**
     * @param legacyName the old file or folder name under the instance config ({@code ModPaths.config(legacyName)})
     * @param legacyInner the file inside that folder, or null when legacyName is the file itself
     * @param sharedName  the file's name in the shared store
     */
    public record Kind(String legacyName, String legacyInner, String sharedName, Scope scope, JsonMerge.Policy policy) {
    }

    public static final Kind CROESUS_LOG = new Kind("killer560smod-croesus-log.json", null, "croesus-log.json",
            Scope.GLOBAL, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            if (path.equals("entries")) return JsonMerge.fields("timestamp", "floor", "chest", "profit");
            if (path.equals("seen")) return JsonMerge.fields("runKey", "chest");
            if (path.equals("resets")) {
                return e -> e.getAsJsonObject().get("atMs").getAsString() + "|" + e.getAsJsonObject().get("filter");
            }
            return null;
        }

        @Override
        public void finish(JsonObject merged) {
            // Claims from several instances interleave: time order, renumbered ("run" is a claim's place in the log).
            JsonArray seen = sortBy(merged, "seen", "timestamp", false);
            while (seen != null && seen.size() > 4000) {
                seen.remove(0); // chests seen are bounded: the oldest go first
            }
            JsonArray entries = sortBy(merged, "entries", "timestamp", false);
            if (entries != null) {
                for (int i = 0; i < entries.size(); i++) {
                    entries.get(i).getAsJsonObject().addProperty("run", i + 1);
                }
            }
        }
    });

    public static final Kind CROESUS_RUNS = new Kind("killer560smod-croesus-runs.json", null, "croesus-runs.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            if (path.equals("runs")) return JsonMerge.fields("id");
            if (path.equals("pages")) return JsonMerge.fields("page");
            return null;
        }
    });

    public static final Kind RNG_ITEM_LOG = new Kind("killer560smod-rng-item-log.json", null, "rng-item-log.json",
            Scope.GLOBAL, JsonMerge.DEFAULT);

    public static final Kind EXPERIMENTS = new Kind("killer560smod-experiments-profit.json", null,
            "experiments-profit.json", Scope.GLOBAL, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            if (path.equals("buckets")) return JsonMerge.fields("account", "accountId", "sbProfile", "modProfile");
            if (path.equals("sessionLog")) return JsonMerge.fields("endedAtMs", "game");
            return null;
        }

        @Override
        public JsonMerge.NumberMode number(String path) {
            for (String c : new String[]{"buckets.[].sessions", "buckets.[].sessionsPerGame.*", "buckets.[].xpGained",
                    "buckets.[].rewardValueCoins", "buckets.[].bitsSpent", "buckets.[].items.*.count",
                    "buckets.[].items.*.value"}) {
                if (JsonMerge.matches(path, c)) return JsonMerge.NumberMode.COUNTER;
            }
            return JsonMerge.matches(path, "totals.trackingSinceMs") ? JsonMerge.NumberMode.MIN : JsonMerge.NumberMode.STATE;
        }

        @Override
        public void finish(JsonObject merged) { sortBy(merged, "sessionLog", "endedAtMs", false); }
    });

    public static final Kind BAZAAR_FLIP = new Kind("killer560smod-bazaarflip-profit.json", null,
            "bazaarflip-profit.json", Scope.GLOBAL, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            return path.equals("cycles") ? JsonMerge.fields("atMs", "productId") : null;
        }

        @Override
        public void finish(JsonObject merged) { sortBy(merged, "cycles", "atMs", false); }
    });

    /** Today's NPC sales for the daily cap: same day adds both instances' sales, else the later day wins. */
    public static final Kind NPC_SOLD = new Kind("killer560smod-bazaarflip-npcsold.json", null, "bazaarflip-npcsold.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public JsonObject custom(JsonObject disk, JsonObject base, JsonObject mine) {
            if (mine == null) return null;
            String day = str(mine, "day") + "|" + str(mine, "account");
            if (disk == null || !day.equals(str(disk, "day") + "|" + str(disk, "account"))) {
                // Another day or account on disk: the later day wins whole.
                return disk != null && str(disk, "day").compareTo(str(mine, "day")) > 0 ? disk.deepCopy() : mine.deepCopy();
            }
            double sold = num(disk, "soldCoins") + num(mine, "soldCoins");
            if (base != null && day.equals(str(base, "day") + "|" + str(base, "account"))) {
                sold -= num(base, "soldCoins");
            }
            JsonObject out = mine.deepCopy();
            out.addProperty("soldCoins", Math.max(0, sold));
            return out;
        }
    });

    public static final Kind RUN_HISTORY = new Kind("killer560smod-runs", "history.json", "run-history.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            return path.equals("runs") ? JsonMerge.fields("startedAtMs", "floor") : null;
        }

        @Override
        public void finish(JsonObject merged) {
            sortBy(merged, "runs", "startedAtMs", true); // newest first, as RunHistoryStore keeps it
        }
    });

    public static final Kind BEST_FRIENDS = new Kind("killer560smod-social", "bestfriends.json", "bestfriends.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            return path.equals("players") ? JsonMerge.fields("uuid") : null;
        }

        @Override
        public JsonMerge.NumberMode number(String path) {
            if (JsonMerge.matches(path, "players.[].totalPartyMs") || JsonMerge.matches(path, "players.[].kuudraRuns")
                    || JsonMerge.matches(path, "players.[].dungeonRunsByFloor.*")) {
                return JsonMerge.NumberMode.COUNTER;
            }
            if (JsonMerge.matches(path, "players.[].firstPartiedAtMs")) return JsonMerge.NumberMode.MIN;
            if (JsonMerge.matches(path, "players.[].lastPartiedAtMs")) return JsonMerge.NumberMode.MAX;
            return JsonMerge.NumberMode.STATE;
        }

        @Override
        public void finish(JsonObject merged) {
            if (merged.has("players") && merged.get("players").isJsonArray()) {
                for (JsonElement e : merged.getAsJsonArray("players")) {
                    JsonObject o = e.getAsJsonObject();
                    if (o.has("totalPartyMs")) {
                        o.addProperty("totalPartySeconds", o.get("totalPartyMs").getAsLong() / 1000L);
                    }
                }
            }
        }
    });

    public static final Kind EGG_TRACKER = new Kind("killer560smod-eggtracker.json", null, "eggtracker.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            return path.equals("hunts") ? JsonMerge.fields("startedMs") : null;
        }

        @Override
        public JsonMerge.NumberMode number(String path) {
            return JsonMerge.matches(path, "hunts.[].startedMs") ? JsonMerge.NumberMode.STATE : JsonMerge.NumberMode.COUNTER;
        }

        @Override
        public void finish(JsonObject merged) { sortBy(merged, "hunts", "startedMs", false); }
    });

    /** How Lucky Are You: per Skyblock profile, attempts, expected drops and drops got (counters), plus a log of the
     *  drops. Dungeon chests are read from {@link #CROESUS_LOG}. */
    /** What the Chocolate Factory menu last showed (the newest reading wins) and the strays caught (counters). */
    public static final Kind CHOCOLATE = new Kind("killer560smod-chocolate-factory-data.json", null, "chocolate.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public JsonMerge.NumberMode number(String path) {
            return JsonMerge.matches(path, "strayCount.*") || JsonMerge.matches(path, "strayChoc.*")
                    ? JsonMerge.NumberMode.COUNTER : JsonMerge.NumberMode.STATE;
        }
    });

    public static final Kind LUCK = new Kind("killer560smod-luck-records.json", null, "luck.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            return path.equals("log") ? JsonMerge.fields("atMs", "drop") : null;
        }

        @Override
        public JsonMerge.NumberMode number(String path) {
            for (String c : new String[]{"profiles.*.attempts.*", "profiles.*.exp.*", "profiles.*.expMf.*",
                    "profiles.*.got.*", "profiles.*.mobs.*.*"}) {
                if (JsonMerge.matches(path, c)) return JsonMerge.NumberMode.COUNTER;
            }
            return JsonMerge.NumberMode.STATE;
        }

        @Override
        public void finish(JsonObject merged) {
            JsonArray log = sortBy(merged, "log", "atMs", false);
            // The counters hold the totals; keep the newest 500 log entries.
            if (log != null && log.size() > 500) {
                JsonArray kept = new JsonArray();
                for (int i = log.size() - 500; i < log.size(); i++) {
                    kept.add(log.get(i));
                }
                merged.add("log", kept);
            }
        }
    });

    /** Carry Tracker: the carries and runs done per player (a counter, by lower-case name), a log of the runs and of the coins paid. */
    public static final Kind CARRY = new Kind("killer560smod-carry-records", "records.json", "carry-tracker.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            return path.equals("log") ? JsonMerge.fields("endedAtMs", "player")
                    : path.equals("coins") ? JsonMerge.fields("t", "player", "got", "gave") : null;
        }

        @Override
        public JsonMerge.NumberMode number(String path) {
            return JsonMerge.matches(path, "counts.*") ? JsonMerge.NumberMode.COUNTER : JsonMerge.NumberMode.STATE;
        }

        @Override
        public void finish(JsonObject merged) {
            keepNewest(merged, "coins", 1000);
            JsonArray log = sortBy(merged, "log", "endedAtMs", false);
            if (log != null && log.size() > 1000) {
                JsonArray kept = new JsonArray();
                for (int i = log.size() - 1000; i < log.size(); i++) {
                    kept.add(log.get(i));
                }
                merged.add("log", kept);
            }
        }
    });

    /** Starred mob looks (type, name, equipment, skin) per room and room-relative block, for {@code roomsim.SimMobLooks}. */
    public static final Kind SIM_MOB_LOOKS = new Kind("killer560smod-sim-mob-looks.json", null, "sim-mob-looks.json",
            Scope.GLOBAL, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            return path.equals("mobs") ? JsonMerge.fields("room", "x", "y", "z", "miniboss") : null;
        }

        @Override
        public JsonMerge.NumberMode number(String path) {
            return JsonMerge.matches(path, "mobs.[].seen") ? JsonMerge.NumberMode.COUNTER : JsonMerge.NumberMode.STATE;
        }
    });

    /** Carnival Tracker: games played and tokens earned are counters, best scores the larger of two, goals and tickets day the last written. */
    public static final Kind CARNIVAL = new Kind("killer560smod-carnival-history.json", null, "carnival-history.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public JsonMerge.NumberMode number(String path) {
            if (JsonMerge.matches(path, "played.*") || path.equals("tokensEarned")) return JsonMerge.NumberMode.COUNTER;
            if (JsonMerge.matches(path, "best.*") || path.equals("goalsReadAtMs")) return JsonMerge.NumberMode.MAX;
            return JsonMerge.NumberMode.STATE;
        }
    });

    /** Swap Accounts: per account (undashed UUID), playtime in ms (counter) and the last time in use (the later one). */
    public static final Kind ACCOUNT_ACTIVITY = new Kind("killer560smod-account-activity.json", null,
            "account-activity.json", Scope.GLOBAL, new JsonMerge.Policy() {
        @Override
        public JsonMerge.NumberMode number(String path) {
            if (JsonMerge.matches(path, "accounts.*.playMs")) return JsonMerge.NumberMode.COUNTER;
            return JsonMerge.matches(path, "accounts.*.lastMs") ? JsonMerge.NumberMode.MAX : JsonMerge.NumberMode.STATE;
        }
    });

    /** Dungeon Sim device practice: per device ("ss", "i4") the best time in ms (smaller wins) and the attempts (counter). */
    public static final Kind SIM_DEVICE_PRACTICE = new Kind("killer560smod-sim-device-practice.json", null,
            "sim-device-practice.json", Scope.GLOBAL, new JsonMerge.Policy() {
        @Override
        public JsonMerge.NumberMode number(String path) {
            if (JsonMerge.matches(path, "*.bestMs")) return JsonMerge.NumberMode.MIN;
            return JsonMerge.matches(path, "*.runs") ? JsonMerge.NumberMode.COUNTER : JsonMerge.NumberMode.STATE;
        }
    });

    /** Your guild's members, per account: "members" = [{name (lower case), rank}]. */
    public static final Kind GUILD_LIST = new Kind("killer560smod-guild-list.json", null, "guild-list.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            return path.equals("members") ? JsonMerge.fields("name") : null;
        }
    });

    /** One entry per key with its time in {@code ms}: the faster entry wins whole. */
    private static final JsonMerge.Policy FASTEST = new JsonMerge.Policy() {
        @Override
        public JsonObject custom(JsonObject disk, JsonObject base, JsonObject mine) {
            if (mine == null) return null;
            JsonObject out = disk == null ? new JsonObject() : disk.deepCopy();
            for (String k : mine.keySet()) {
                if (!out.has(k) || mine.getAsJsonObject(k).get("ms").getAsLong() < out.getAsJsonObject(k).get("ms").getAsLong()) {
                    out.add(k, mine.get(k).deepCopy());
                }
            }
            return out;
        }
    };

    /** The player's best uploaded time per website board: {@code {"f7": {"ms": N, "at": N}, ...}}. */
    public static final Kind BOARD_BESTS = new Kind("killer560smod-board-bests.json", null, "board-bests.json",
            Scope.ACCOUNT, FASTEST);

    /** Split Timers' Best Run Pace: the fastest S or S+ run per floor, {@code {"F7": {"ms": N, "at": N, "splits": {"Maxor": N}}}}. */
    public static final Kind BEST_SPLITS = new Kind("killer560smod-best-splits.json", null, "best-splits.json",
            Scope.ACCOUNT, FASTEST);

    /** Room Times: per floor and room the best clear and the best full set of secrets in ms (smaller wins), each one's summed time and count (counters). */
    public static final Kind ROOM_TIMES = new Kind("killer560smod-room-times.json", null, "room-times.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public JsonMerge.NumberMode number(String path) {
            return path.endsWith("Best") ? JsonMerge.NumberMode.MIN : JsonMerge.NumberMode.COUNTER;
        }
    });

    /** Dungeon Sim Weak-Room Drills: per room (under "rooms") the best clear time in ms (smaller wins), the last, the summed time and the clears (counters). */
    public static final Kind SIM_ROOM_DRILLS = new Kind("killer560smod-sim-room-drills.json", null,
            "sim-room-drills.json", Scope.GLOBAL, new JsonMerge.Policy() {
        @Override
        public JsonMerge.NumberMode number(String path) {
            if (JsonMerge.matches(path, "rooms.*.bestMs")) return JsonMerge.NumberMode.MIN;
            return JsonMerge.matches(path, "rooms.*.totalMs") || JsonMerge.matches(path, "rooms.*.runs")
                    ? JsonMerge.NumberMode.COUNTER : JsonMerge.NumberMode.STATE;
        }
    });

    /** Learned Room Costs: per room name {"s": the last clear times in seconds, "n": clears counted}. */
    public static final Kind ROOM_COSTS = new Kind("killer560smod-room-costs.json", null, "room-costs.json",
            Scope.GLOBAL, new JsonMerge.Policy() {
        @Override
        public JsonMerge.NumberMode number(String path) {
            return JsonMerge.matches(path, "*.n") ? JsonMerge.NumberMode.COUNTER : JsonMerge.NumberMode.STATE;
        }
    });

    /** Dungeons Autopilot estimate corrections: per "KIND:room" {"s": the last real / estimated work ratios, "n": actions counted}. */
    public static final Kind AUTOPILOT_COSTS = new Kind("killer560smod-autopilot-costs.json", null, "autopilot-costs.json",
            Scope.GLOBAL, ROOM_COSTS.policy());

    /** Auto Routes node costs: per node kind ("PATH_SRC+await") {"s": the last run ticks nodes of that kind took, "n": nodes counted}. */
    public static final Kind ROUTE_TIMES = new Kind("killer560smod-route-times.json", null, "route-times.json",
            Scope.GLOBAL, ROOM_COSTS.policy());

    /** Whole Auto Routes runs: per room {"s": the seconds its last ones took, "n": runs counted, "h": the route's content tag}. */
    public static final Kind ROUTE_RUNS = new Kind("killer560smod-route-runs.json", null, "route-runs.json",
            Scope.GLOBAL, ROOM_COSTS.policy());

    /** Full clears' times (autosecret/ClearEta): per "floor|run or left|actions left / 3" {"s": the last seconds, "n": counted}. */
    public static final Kind CLEAR_TIMES = new Kind("killer560smod-clear-times.json", null, "clear-times.json",
            Scope.ACCOUNT, ROOM_COSTS.policy());

    /** Secrets his route ended with where the room data cannot say (covsecrets-1202): per room {"s": counted at the route's
     *  end, "n": runs, "h": the route's content tag}. */
    public static final Kind COVERED_SECRETS = new Kind("killer560smod-covered-secrets.json", null, "covered-secrets.json",
            Scope.GLOBAL, ROOM_COSTS.policy());

    /** Which secrets his routes leave (autoroutes/MissedSecrets): per "room|kind x,y,z" {"s": 1 taken / 0 left at each run's
     *  end, "h": the route's content tag}; "...|hand" his own pickups, "...|fetch" seconds a fetch took. */
    public static final Kind MISSED_SECRETS = new Kind("killer560smod-missed-secrets.json", null, "missed-secrets.json",
            Scope.GLOBAL, ROOM_COSTS.policy());

    /** Invisibug Highlight's learned Galatea spots: "spots" = [{k ("x,y,z" to 0.1), x, y, z}]; the mod keeps at most 64. */
    public static final Kind INVISIBUG_SPOTS = new Kind("killer560smod-invisibug-spots.json", null, "invisibug-spots.json",
            Scope.GLOBAL, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            return path.equals("spots") ? JsonMerge.fields("k") : null;
        }
    });

    /** Trade Log: "trades" = [{t (ms), with, gave, got, gaveValue, gotValue, gotCoins, priced, soldFor and soldAt {got index:
     *  coins an auction of that item paid out, when}}], keyed by time and partner, newest 500 kept; "unmatched" = [{t, item,
     *  for, holders}], the auction sales no single trade could take, newest 50 kept. */
    public static final Kind TRADE_LOG = new Kind("killer560smod-trade-log.json", null, "trade-log.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            return path.equals("trades") ? JsonMerge.fields("t", "with") : path.equals("unmatched") ? JsonMerge.fields("t", "item") : null;
        }

        @Override
        public void finish(JsonObject merged) {
            keepNewest(merged, "trades", 500);
            keepNewest(merged, "unmatched", 50);
        }
    });

    /** Flip hold history (fliphub/FlipSpeed): "ah" and "bz", per item {"n": flips finished, "h": their hours together,
     *  "s1"/"s2": the last two struggles, "start": a running flip's start, "seen", "name"}; the mod keeps at most 400 a side. */
    public static final Kind FLIP_SPEED = new Kind("killer560smod-flip-speed.json", null, "flip-speed.json",
            Scope.GLOBAL, new JsonMerge.Policy() {
        @Override
        public JsonMerge.NumberMode number(String path) {
            return JsonMerge.matches(path, "*.*.n") || JsonMerge.matches(path, "*.*.h") ? JsonMerge.NumberMode.COUNTER
                    : JsonMerge.NumberMode.STATE;
        }
    });

    /** Whole dungeon floors seen (livemap/SeenFloors), what Predict Unseen Rooms learns from: "floors" = [{f: the floor as
     *  text, t (ms)}], one a floor, newest 2,000 kept. No player and no room content is in it. */
    public static final Kind DUNGEON_FLOORS = new Kind("killer560smod-dungeon-floors.json", null, "dungeon-floors.json",
            Scope.GLOBAL, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            return path.equals("floors") ? JsonMerge.fields("f") : null;
        }

        @Override
        public void finish(JsonObject merged) {
            keepNewest(merged, "floors", 2000);
        }
    });

    /** Max Unsold Per Item (ahflip/AhUnsold): "copies" = [{t (ms bought), key, name, sold}], one a flip bought and
     *  not collected for yet; the mod keeps 30 days, at most 500. */
    public static final Kind AH_UNSOLD = new Kind("killer560smod-ahflip-unsold.json", null, "ahflip-unsold.json",
            Scope.ACCOUNT, new JsonMerge.Policy() {
        @Override
        public Function<JsonElement, String> arrayKey(String path) {
            return path.equals("copies") ? JsonMerge.fields("t", "key") : null;
        }
    });

    public static final List<Kind> ALL = List.of(CROESUS_LOG, CROESUS_RUNS, RNG_ITEM_LOG, EXPERIMENTS, BAZAAR_FLIP,
            NPC_SOLD, RUN_HISTORY, BEST_FRIENDS, EGG_TRACKER, CHOCOLATE, LUCK, CARRY, SIM_MOB_LOOKS, CARNIVAL, ACCOUNT_ACTIVITY, GUILD_LIST, BOARD_BESTS, BEST_SPLITS, ROOM_TIMES,
            SIM_DEVICE_PRACTICE, ROOM_COSTS, AUTOPILOT_COSTS, ROUTE_TIMES, ROUTE_RUNS, COVERED_SECRETS, MISSED_SECRETS,
            SIM_ROOM_DRILLS, INVISIBUG_SPOTS, FLIP_SPEED, TRADE_LOG, AH_UNSOLD, DUNGEON_FLOORS, CLEAR_TIMES);

    /** Sorts the array {@code key} of {@code root} by its "t" and drops all but the newest {@code keep}. */
    static void keepNewest(JsonObject root, String key, int keep) {
        JsonArray log = sortBy(root, key, "t", false);
        if (log != null && log.size() > keep) {
            JsonArray kept = new JsonArray();
            for (int i = log.size() - keep; i < log.size(); i++) {
                kept.add(log.get(i));
            }
            root.add(key, kept);
        }
    }

    /** Sorts the array {@code key} of {@code root} by a field (numbers, or ISO timestamps as strings); returns it. */
    static JsonArray sortBy(JsonObject root, String key, String field, boolean descending) {
        if (!root.has(key) || !root.get(key).isJsonArray()) return null;
        List<JsonElement> list = new ArrayList<>();
        root.getAsJsonArray(key).forEach(list::add);
        Comparator<JsonElement> cmp = Comparator.comparing(e -> sortKey(e, field));
        list.sort(descending ? cmp.reversed() : cmp);
        JsonArray out = new JsonArray();
        list.forEach(out::add);
        root.add(key, out);
        return out;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    private static double num(JsonObject o, String k) {
        try {
            return o.has(k) ? o.get(k).getAsDouble() : 0;
        } catch (RuntimeException bad) {
            return 0;
        }
    }

    private static String sortKey(JsonElement e, String field) {
        try {
            JsonElement v = e.getAsJsonObject().get(field);
            return v.getAsJsonPrimitive().isNumber() ? String.format("%020d", v.getAsLong()) : v.getAsString();
        } catch (RuntimeException bad) {
            return "";
        }
    }
}
