package com.killer560.hub.ahflip;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.fliphub.FlipHub;
import com.killer560.hub.fliphub.FlipSpeed;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModLog;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * The flips bought on the Auction House and not sold yet, one entry a copy, for Max Unsold Per Item. In the
 * shared store, per account: a restart, another instance and a limit turned on later all count them.
 *
 * <p>The file is the truth: every change runs on the shared writer as read, edit, save, and publishes the new counts. A
 * buy also counts from the moment it is made, so the next copy waiting in the queue already sees it.
 */
public final class AhUnsold {

    private static final Logger LOGGER = ModLog.get("killer560smod-ahflip");

    /** "You collected N coins from selling NAME to [RANK] BUYER in an auction!". Anchored, bounded; NAME may hold " to ". */
    static final Pattern COLLECTED_LINE = Pattern.compile(
            "^You collected [\\d,]{1,15} coins from selling (.{1,80}) to (?:\\[[^]]{1,12}] )?[A-Za-z0-9_]{1,16} in an auction!$");
    /** A copy he kept, traded away or sold without the mod stops counting after this long. */
    private static final long KEEP_MS = 30L * 24 * 3_600_000L;
    private static final int MAX_COPIES = 500;

    /** Unsold copies per item key as the file last held them; null until it is read. */
    private static Map<String, Integer> counts;
    private static boolean asked;
    /** Buys that are not in {@link #counts} yet. */
    private static final Map<String, Integer> LANDING = new HashMap<>();
    private static long lastT;

    private AhUnsold() {
    }

    /** Unsold copies of {@code key}; -1 while the file is still being read. */
    static synchronized int held(String key) {
        return known() ? counts.getOrDefault(key, 0) + LANDING.getOrDefault(key, 0) : -1;
    }

    /** Every unsold copy, for the menu; -1 while the file is still being read. */
    public static synchronized int total() {
        return known() ? sum(counts) + sum(LANDING) : -1;
    }

    private static int sum(Map<String, Integer> m) {
        return m.values().stream().mapToInt(Integer::intValue).sum();
    }

    private static boolean known() {
        if (counts == null && !asked) {
            asked = true;
            change(null, copies -> {
            });
        }
        return counts != null;
    }

    /** Reads the file again before the next answer: another game or account may have changed it. */
    static synchronized void refresh() {
        counts = null;
        asked = false;
    }

    /** A flip was bought. Kept with the limit off too, so turning it on finds the copies already there. */
    static synchronized void bought(String key, String name) {
        lastT = Math.max(lastT + 1, System.currentTimeMillis()); // with the key, the entry's identity in the file
        JsonObject copy = new JsonObject();
        copy.addProperty("t", lastT);
        copy.addProperty("key", key);
        copy.addProperty("name", name);
        LANDING.merge(key, 1, Integer::sum);
        change(key, copies -> copies.add(copy));
    }

    /** "[Auction] X bought NAME": that copy is sold and waits for its collected line. */
    static void sold(String name) {
        change(null, copies -> {
            JsonObject c = find(copies, name, false);
            holdEnds(c, name);
            if (c != null) {
                c.addProperty("sold", true);
            }
        });
    }

    /** "You collected N coins from selling NAME": the copy its sale line marked goes, or one that sold while he was away. */
    static void collected(String name) {
        change(null, copies -> {
            JsonObject c = find(copies, name, true);
            if (c == null || !isSold(c)) {
                holdEnds(c, name);
            }
            copies.remove(c);
        });
    }

    /** Its coins are back: the copy {@code c}, by its key (he may have reforged it), or one this file does not hold, by name. */
    private static void holdEnds(JsonObject c, String line) {
        String key = c == null ? null : ConfigJson.getString(c, "key", "");
        FlipSpeed.whenRead(() -> {
            if (key == null) {
                FlipSpeed.finishedByName(line);
            } else {
                FlipSpeed.finished(FlipHub.Side.AH, key);
            }
        });
    }

    /** The menu's Forget button: no copy counts any more. */
    public static void forget() {
        change(null, List::clear);
    }

    /** The copy a line about {@code line} means: the longest name in it (a reforge adds a word), then one already marked
     *  sold ({@code soldToo}), then the oldest. */
    private static JsonObject find(List<JsonObject> copies, String line, boolean soldToo) {
        String in = AhFlipMacro.loose(line);
        return copies.stream().filter(c -> (soldToo || !isSold(c)) && !name(c).isEmpty() && in.contains(name(c)))
                .min(Comparator.comparingInt((JsonObject c) -> -name(c).length()).thenComparing(c -> !isSold(c))
                        .thenComparingLong(AhUnsold::boughtAt)).orElse(null);
    }

    private static String name(JsonObject c) {
        return AhFlipMacro.loose(ConfigJson.getString(c, "name", ""));
    }

    private static boolean isSold(JsonObject c) {
        return ConfigJson.getBool(c, "sold", false);
    }

    private static long boughtAt(JsonObject c) {
        return ConfigJson.getLong(c, "t", 0L);
    }

    /** Runs {@code edit} over the file's copies on the shared writer, saves what changed, publishes the counts.
     *  {@code bought}: the key of the buy this change lands (null: none). */
    private static void change(String bought, Consumer<List<JsonObject>> edit) {
        SharedFile file = SharedRecords.file(RecordCatalog.AH_UNSOLD); // now: he may switch accounts before the writer runs
        SharedWriter.submit(() -> {
            JsonArray was = ConfigJson.getArray(SharedRecords.load(file), "copies");
            List<JsonObject> copies = new ArrayList<>();
            if (was != null) {
                for (JsonElement e : was) {
                    if (e.isJsonObject()) {
                        copies.add(e.getAsJsonObject().deepCopy());
                    }
                }
            }
            edit.accept(copies);
            long oldest = System.currentTimeMillis() - KEEP_MS;
            copies.removeIf(c -> boughtAt(c) < oldest);
            if (copies.size() > MAX_COPIES) {
                copies.subList(0, copies.size() - MAX_COPIES).clear();
            }
            JsonArray list = new JsonArray();
            Map<String, Integer> now = new HashMap<>();
            for (JsonObject c : copies) {
                list.add(c);
                if (!isSold(c)) {
                    now.merge(ConfigJson.getString(c, "key", ""), 1, Integer::sum);
                }
            }
            if (!list.equals(was == null ? new JsonArray() : was)) {
                JsonObject root = new JsonObject();
                root.add("copies", list);
                SharedRecords.save(file, root);
                LOGGER.info("[AhFlip] Unsold flips: {}", now);
            }
            synchronized (AhUnsold.class) {
                if (file == SharedRecords.file(RecordCatalog.AH_UNSOLD)) {
                    counts = now;
                }
                if (bought != null) {
                    LANDING.computeIfPresent(bought, (k, n) -> n > 1 ? n - 1 : null);
                }
            }
        });
    }
}
