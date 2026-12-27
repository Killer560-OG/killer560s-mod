package com.killer560.hub.livemap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.livemap.predict.LayoutGuesser;
import com.killer560.hub.livemap.predict.LayoutModel;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The whole floors seen on this PC, kept as a record so Predict Unseen Rooms guesses better with every run. Runs on the
 * guess's own thread only (tests aside), so never without that switch or a feature that asks for the guess. Nothing is sent.
 */
final class SeenFloors {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-livemap");
    private static final int KEEP = 2000;
    /** Each floor and when it was seen, oldest first; null until read. */
    private static Map<String, Long> floors;

    private SeenFloors() {
    }

    /** Reads the record the first time a guess is asked for. */
    static synchronized void load() {
        if (floors != null) {
            return;
        }
        floors = new LinkedHashMap<>();
        try {
            JsonObject root = SharedRecords.load(SharedRecords.file(RecordCatalog.DUNGEON_FLOORS));
            if (root.get("floors") instanceof JsonArray kept) {
                for (JsonElement e : kept) {
                    floors.put(e.getAsJsonObject().get("f").getAsString(), e.getAsJsonObject().get("t").getAsLong());
                }
            }
            LayoutModel.learn(floors);
        } catch (RuntimeException e) {
            LOGGER.warn("[LayoutGuess] the floors seen so far could not be read", e);
        }
    }

    /** Keeps the floor once all of it is known; the same floor counts once. */
    static synchronized void seen(LayoutGuesser.View view) {
        String floor = view.text();
        if (floor == null) {
            return;
        }
        load();
        long now = System.currentTimeMillis();
        if (floors.putIfAbsent(floor, now) != null) {
            return;
        }
        if (floors.size() > KEEP) {
            floors.remove(floors.keySet().iterator().next());
        }
        LayoutModel.learn(floors);
        JsonObject entry = new JsonObject();
        entry.addProperty("f", floor);
        entry.addProperty("t", now);
        SharedFile file = SharedRecords.file(RecordCatalog.DUNGEON_FLOORS);
        SharedWriter.submit(() -> SharedRecords.update(file, null, root -> {
            if (!(root.get("floors") instanceof JsonArray)) {
                root.add("floors", new JsonArray());
            }
            root.getAsJsonArray("floors").add(entry);
        }));
        LOGGER.info("[LayoutGuess] kept a whole floor {} ({} known)", floor.charAt(0), floors.size());
    }

    /** Test hook: forgets what is in memory, as a restart does. */
    static synchronized void reloadForTest() {
        floors = null;
    }
}
