package com.killer560.hub.autoclear;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A bounded store of measured numbers by key in the shared store: per key the last {@code keep} samples and a count
 * ({"s": [...], "n": count}), read as a median. {@link RoomCosts} (clear seconds per room) and the Dungeons Autopilot's
 * estimate corrections ({@code AutopilotEstimates}) are each one of these. The disk is read on first use and written
 * after each sample, both on {@link SharedWriter}, never on the tick.
 */
public final class CostSamples {

    private final RecordCatalog.Kind kind;
    private final int keep;
    private final int maxKeys;
    private final Map<String, List<Double>> samples = new HashMap<>();
    private final Map<String, Integer> count = new HashMap<>();
    /** key -> {median, samples held}; rebuilt on each change. */
    private volatile Map<String, double[]> medians = Map.of();
    private boolean loadStarted = false;

    public CostSamples(RecordCatalog.Kind kind, int keep, int maxKeys) {
        this.kind = kind;
        this.keep = keep;
        this.maxKeys = maxKeys;
    }

    /** {@code key}'s {median, samples held}, or null when it has none. */
    public double[] median(String key) {
        ensureLoaded();
        return key == null ? null : medians.get(key);
    }

    /** How many samples {@code key} has ever been given (0 unknown). */
    public int count(String key) {
        synchronized (samples) {
            return count.getOrDefault(key, 0);
        }
    }

    /** One more sample for {@code key}: kept, and the record saved off this thread. */
    public void add(String key, double value) {
        ensureLoaded();
        JsonObject snapshot;
        synchronized (samples) {
            if (!samples.containsKey(key) && samples.size() >= maxKeys) {
                return;
            }
            List<Double> s = samples.computeIfAbsent(key, k -> new ArrayList<>());
            s.add(value);
            if (s.size() > keep) {
                s.remove(0);
            }
            count.merge(key, 1, Integer::sum);
            rebuild();
            snapshot = toJson();
        }
        SharedWriter.submit(() -> merge(SharedRecords.save(SharedRecords.file(kind), snapshot)));
    }

    /** Testkit: forgets what is in memory and reads the file again (what a restart does). */
    public void reloadForTest() {
        SharedWriter.drain(5000);
        synchronized (samples) {
            samples.clear();
            count.clear();
            medians = Map.of();
            loadStarted = true;
        }
        merge(SharedRecords.load(SharedRecords.file(kind)));
    }

    private void ensureLoaded() {
        synchronized (samples) {
            if (loadStarted) {
                return;
            }
            loadStarted = true;
        }
        SharedWriter.submit(() -> merge(SharedRecords.load(SharedRecords.file(kind))));
    }

    /** Takes the disk's figures for keys this session has not recorded (so a late load never drops a new sample). */
    private void merge(JsonObject disk) {
        if (disk == null) {
            return;
        }
        synchronized (samples) {
            for (Map.Entry<String, JsonElement> e : disk.entrySet()) {
                if (samples.containsKey(e.getKey()) || !e.getValue().isJsonObject() || samples.size() >= maxKeys) {
                    continue;
                }
                JsonObject o = e.getValue().getAsJsonObject();
                List<Double> s = new ArrayList<>();
                if (o.has("s") && o.get("s").isJsonArray()) {
                    for (JsonElement x : o.getAsJsonArray("s")) {
                        s.add(x.getAsDouble());
                    }
                }
                samples.put(e.getKey(), s);
                count.put(e.getKey(), o.has("n") ? o.get("n").getAsInt() : s.size());
            }
            rebuild();
        }
    }

    private void rebuild() {
        Map<String, double[]> m = new HashMap<>();
        for (Map.Entry<String, List<Double>> e : samples.entrySet()) {
            if (!e.getValue().isEmpty()) {
                m.put(e.getKey(), new double[]{median(e.getValue()), e.getValue().size()});
            }
        }
        medians = m;
    }

    static double median(List<Double> v) {
        List<Double> c = new ArrayList<>(v);
        Collections.sort(c);
        int n = c.size();
        return n % 2 == 1 ? c.get(n / 2) : (c.get(n / 2 - 1) + c.get(n / 2)) / 2.0;
    }

    private JsonObject toJson() {
        JsonObject o = new JsonObject();
        for (Map.Entry<String, List<Double>> e : samples.entrySet()) {
            JsonObject r = new JsonObject();
            JsonArray a = new JsonArray();
            for (double d : e.getValue()) {
                a.add(Math.round(d * 100) / 100.0);
            }
            r.add("s", a);
            r.addProperty("n", count.getOrDefault(e.getKey(), a.size()));
            o.add(e.getKey(), r);
        }
        return o;
    }
}
