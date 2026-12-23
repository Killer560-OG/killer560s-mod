package com.killer560.hub.f7spots;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/** A card's own saved spots, oldest first ({@code spots} in its file). A hand-edited entry without a usable x/y/z is skipped alone. */
public final class SpotList<T> {

    private final List<T> spots = new ArrayList<>();
    private final Function<JsonObject, T> read;
    private final Function<T, JsonObject> write;

    SpotList(Function<JsonObject, T> read, Function<T, JsonObject> write) {
        this.read = read;
        this.write = write;
    }

    void load(JsonObject obj) {
        JsonArray saved = ConfigJson.getArray(obj, "spots");
        for (JsonElement e : saved == null ? new JsonArray() : saved) {
            if (e.isJsonObject() && !Double.isNaN(coord(e, "x") + coord(e, "y") + coord(e, "z"))) {
                spots.add(read.apply(e.getAsJsonObject()));
            }
        }
    }

    private static double coord(JsonElement e, String axis) {
        return ConfigJson.getDouble(e.getAsJsonObject(), axis, Double.NaN);
    }

    void save(JsonObject obj) {
        JsonArray out = new JsonArray();
        spots.forEach(s -> out.add(write.apply(s)));
        obj.add("spots", out);
    }

    public List<T> all() {
        return Collections.unmodifiableList(spots);
    }

    public void add(T spot) {
        spots.add(spot);
    }

    public void removeLast() {
        if (!spots.isEmpty()) {
            spots.remove(spots.size() - 1);
        }
    }
}
