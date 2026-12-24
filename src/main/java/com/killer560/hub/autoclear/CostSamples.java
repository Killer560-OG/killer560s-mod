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
 * ({"s": [...], "n": count}, and "h": the tag they were measured under, if any), read as a median or a mean. A sample under
 * another tag than the key's starts the key over (ap-adaptive-estimates-1129: a route's factors are tagged with the route's
 * content, so an edited route starts fresh). {@link RoomCosts} (clear seconds per room) and the Dungeons Autopilot's
 * estimate corrections ({@code AutopilotEstimates}) are each one of these. The disk is read on first use and written
 * after new samples (one queued save at a time), both on {@link SharedWriter}, never on the tick.
 */
public final class CostSamples {

    private final RecordCatalog.Kind kind;
    private final int keep;
    private final int maxKeys;
    private final Map<String, List<Double>> samples = new HashMap<>();
    private final Map<String, Integer> count = new HashMap<>();
    private final Map<String, String> tags = new HashMap<>();
    /** key -> {median, samples held, mean}; rebuilt on each change. */
    private volatile Map<String, double[]> medians = Map.of();
    private boolean loadStarted = false;
    /** A save is queued and has not taken its snapshot yet: further samples ride on it. */
    private boolean savePending = false;

    public CostSamples(RecordCatalog.Kind kind, int keep, int maxKeys) {
        this.kind = kind;
        this.keep = keep;
        this.maxKeys = maxKeys;
    }

    /** {@code key}'s {median, samples held, mean}, or null when it has none. */
    public double[] median(String key) {
        ensureLoaded();
        return key == null ? null : medians.get(key);
    }

    /** The tag {@code key}'s samples were measured under, or null (untagged, or no samples). */
    public String tag(String key) {
        ensureLoaded();
        synchronized (samples) {
            return tags.get(key);
        }
    }

    /** How many samples {@code key} has ever been given (0 unknown). */
    public int count(String key) {
        synchronized (samples) {
            return count.getOrDefault(key, 0);
        }
    }

    /** One more sample for {@code key}: kept, and the record saved off this thread. */
    public void add(String key, double value) {
        add(key, null, value);
    }

    /** One more sample for {@code key} measured under {@code tag}: a key holding another tag's samples starts over. */
    public void add(String key, String tag, double value) {
        ensureLoaded();
        synchronized (samples) {
            if (!samples.containsKey(key) && samples.size() >= maxKeys) {
                return;
            }
            if (!java.util.Objects.equals(tags.get(key), tag)) {
                samples.remove(key);
                count.remove(key);
                if (tag == null) {
                    tags.remove(key);
                } else {
                    tags.put(key, tag);
                }
            }
            List<Double> s = samples.computeIfAbsent(key, k -> new ArrayList<>());
            s.add(value);
            if (s.size() > keep) {
                s.remove(0);
            }
            count.merge(key, 1, Integer::sum);
            rebuild();
            if (savePending) {
                return;
            }
            savePending = true;
        }
        SharedWriter.submit(this::save);
    }

    private void save() {
        JsonObject snapshot;
        synchronized (samples) {
            savePending = false;
            snapshot = toJson();
        }
        merge(SharedRecords.saveAndReload(SharedRecords.file(kind), snapshot), false);
    }

    /** Testkit: forgets what is in memory and reads the file again (what a restart does). */
    public void reloadForTest() {
        SharedWriter.drain(5000);
        synchronized (samples) {
            samples.clear();
            count.clear();
            tags.clear();
            medians = Map.of();
            loadStarted = true;
        }
        merge(SharedRecords.load(SharedRecords.file(kind)), true);
    }

    /** Testkit: forgets every sample, in memory and in the store's file. */
    public void clearForTest() {
        SharedWriter.drain(5000);
        synchronized (samples) {
            samples.clear();
            count.clear();
            tags.clear();
            medians = Map.of();
            loadStarted = true;
        }
        SharedWriter.submit(() -> SharedRecords.save(SharedRecords.file(kind), new JsonObject()));
        SharedWriter.drain(5000);
    }

    private void ensureLoaded() {
        synchronized (samples) {
            if (loadStarted) {
                return;
            }
            loadStarted = true;
        }
        SharedWriter.submit(() -> merge(SharedRecords.load(SharedRecords.file(kind)), true));
    }

    /**
     * Takes the disk's figures for keys this session has not recorded. On the {@code first} read, samples taken before it go on
     * top of the disk's: the disk is the merge base from here on, so a key left at its early samples would lose the rest there.
     */
    private void merge(JsonObject disk, boolean first) {
        if (disk == null) {
            return;
        }
        synchronized (samples) {
            for (Map.Entry<String, JsonElement> e : disk.entrySet()) {
                if (!e.getValue().isJsonObject()) {
                    continue;
                }
                JsonObject o = e.getValue().getAsJsonObject();
                String tag = o.has("h") && o.get("h").isJsonPrimitive() ? o.get("h").getAsString() : null;
                List<Double> early = samples.get(e.getKey());
                if (early == null ? samples.size() >= maxKeys : !first || !java.util.Objects.equals(tag, tags.get(e.getKey()))) {
                    continue;
                }
                List<Double> s = new ArrayList<>();
                if (o.has("s") && o.get("s").isJsonArray()) {
                    for (JsonElement x : o.getAsJsonArray("s")) {
                        s.add(x.getAsDouble());
                    }
                }
                count.merge(e.getKey(), o.has("n") ? o.get("n").getAsInt() : s.size(), Integer::sum);
                if (early != null) {
                    s.addAll(early);
                    s.subList(0, Math.max(0, s.size() - keep)).clear();
                }
                samples.put(e.getKey(), s);
                if (tag != null) {
                    tags.put(e.getKey(), tag);
                }
            }
            rebuild();
        }
    }

    private void rebuild() {
        Map<String, double[]> m = new HashMap<>();
        for (Map.Entry<String, List<Double>> e : samples.entrySet()) {
            if (!e.getValue().isEmpty()) {
                double sum = 0;
                for (double d : e.getValue()) {
                    sum += d;
                }
                m.put(e.getKey(), new double[]{median(e.getValue()), e.getValue().size(), sum / e.getValue().size()});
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
            if (tags.containsKey(e.getKey())) {
                r.addProperty("h", tags.get(e.getKey()));
            }
            o.add(e.getKey(), r);
        }
        return o;
    }
}
