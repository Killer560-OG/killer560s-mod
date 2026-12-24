package com.killer560.hub.autoupdate;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.modules.pack.ModulePack;
import com.killer560.hub.util.ConfigJson;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A jar built from a pick of modules: which features it should hold next (a change waiting for its jar to run), the
 * new features offered and those declined. Kept beside the staging folder under a name no profile carries, writes or
 * resets. A full jar has no pick and none of this applies.
 */
public final class FeaturePicks {

    private static final String FILE = "feature-picks.json";

    private FeaturePicks() {
    }

    /** False in a full jar (and a jar the assembler did not write): its Auto Update and menu stay as they were. */
    public static boolean active() {
        return !Modules.full();
    }

    private static Path file() {
        return AutoUpdateConfig.stagingDir().resolveSibling(FILE);
    }

    private static JsonObject read() {
        JsonObject o = AutoUpdater.readJson(file());
        return o == null ? new JsonObject() : o;
    }

    /** What the next jar should hold: the waiting change, else this jar's own pick. */
    public static List<String> wanted() {
        JsonObject o = read();
        return o.has("pending") ? strings(o.getAsJsonArray("pending")) : Modules.picked();
    }

    /** The variant the next jar is built as: a cheat module added to a legit jar makes it a cheat jar. */
    public static String variant() {
        String v = AutoUpdater.str(read(), "variant");
        return v == null ? BuildInfo.variant() : v;
    }

    /** Whether the waiting change differs from this jar. */
    public static boolean changed() {
        return !new HashSet<>(wanted()).equals(new HashSet<>(Modules.picked())) || !variant().equals(BuildInfo.variant());
    }

    /** Records the change; the next stage or check builds it. */
    public static void setPending(Collection<String> ids, String variant) {
        JsonObject o = read();
        o.add("pending", array(ids));
        o.addProperty("variant", variant);
        ConfigJson.write(file(), o);
    }

    /** At boot: a change this jar already is gets forgotten. */
    static void settle() {
        JsonObject o = read();
        if (o.has("pending") && !changed()) {
            o.remove("pending");
            o.remove("variant");
            ConfigJson.write(file(), o);
        }
    }

    /** Ids never offered as new: this jar's catalog plus the declined ones. Null (offer none) without a catalog or
     *  with the switch off. */
    static Set<String> skip() {
        JsonObject catalog = catalog();
        if (catalog == null || !AutoUpdateConfig.getInstance().isNewFeatures()) {
            return null;
        }
        Set<String> out = new HashSet<>(strings(read().getAsJsonArray("declined")));
        for (String rows : List.of("modules", "needsCheat")) {
            if (catalog.has(rows)) {
                catalog.getAsJsonArray(rows).forEach(e -> out.add(AutoUpdater.str(e.getAsJsonObject(), "id")));
            }
        }
        return out;
    }

    /** New features waiting for an answer (id to name). */
    public static Map<String, String> offered() {
        Map<String, String> out = new LinkedHashMap<>();
        if (read().get("offer") instanceof JsonObject offer) {
            offer.entrySet().forEach(e -> out.put(e.getKey(), e.getValue().getAsString()));
        }
        return out;
    }

    static void offer(Map<String, String> fresh) {
        JsonObject o = read();
        JsonObject offer = o.get("offer") instanceof JsonObject old ? old : new JsonObject();
        fresh.forEach(offer::addProperty);
        o.add("offer", offer);
        ConfigJson.write(file(), o);
    }

    /** The offer is answered: the ticked ids go into the pick by the caller, the rest are never offered again. */
    public static void answered(Collection<String> taken) {
        JsonObject o = read();
        List<String> declined = strings(o.getAsJsonArray("declined"));
        offered().keySet().stream().filter(id -> !taken.contains(id) && !declined.contains(id)).forEach(declined::add);
        o.add("declined", array(declined));
        o.remove("offer");
        ConfigJson.write(file(), o);
    }

    /** The module catalog this jar carries (every module of its build), or null. Read off the render thread. */
    public static JsonObject catalog() {
        try (InputStream in = FeaturePicks.class.getResourceAsStream("/" + ModulePack.MODULE_CATALOG)) {
            return in == null ? null
                    : JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }

    private static List<String> strings(JsonArray a) {
        List<String> out = new ArrayList<>();
        if (a != null) {
            for (JsonElement e : a) {
                out.add(e.getAsString());
            }
        }
        return out;
    }

    private static JsonArray array(Collection<String> ids) {
        JsonArray a = new JsonArray();
        ids.forEach(a::add);
        return a;
    }
}
