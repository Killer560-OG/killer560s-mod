package com.killer560.hub.autoupdate;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.modules.pack.ModuleSet;
import com.killer560.hub.util.RemoveFor20;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * The features a picked jar can hold, as its module catalog lists them, whether or not they are in the jar. Parsed once, on
 * a pool thread, by the first screen that asks ({@link #load}); a full jar never asks.
 */
public final class FeatureList {

    /** Not offered before 2.0 (the Remove for 2.0 list). */
    private static final Set<String> BEFORE_20_HIDDEN = Set.of("mining", "foraging", "gardenplotmenu", "antimacro", "routes");

    /** One module. {@code parts} are the cards it brings when they are not just its own name, {@code cheatParts} the ones only a
     *  cheat jar has; {@code listed} is false for libraries, core and what is held back until after 2.0. */
    public record Feature(String id, String name, String category, String blurb, List<String> parts, List<String> cheatParts,
                          List<String> requires, boolean always, boolean listed) {

        /** Nothing of it works in a legit jar. */
        public boolean cheatOnly() {
            return parts.isEmpty() && !cheatParts.isEmpty();
        }

        /** In this jar and usable: a legit jar can carry a cheat feature's module, which does nothing there. */
        public boolean installed() {
            return Modules.installed(id) && (!cheatOnly() || "cheat".equals(BuildInfo.variant()));
        }
    }

    private static CompletableFuture<FeatureList> loaded;

    private final Map<String, Feature> all = new LinkedHashMap<>();

    /** The list, being read or ready. Client thread. */
    public static CompletableFuture<FeatureList> load() {
        if (loaded == null) {
            loaded = CompletableFuture.supplyAsync(() -> new FeatureList(FeaturePicks.catalog()));
        }
        return loaded;
    }

    private FeatureList(JsonObject catalog) {
        if (catalog == null) {
            return;
        }
        for (String rows : List.of("modules", "needsCheat")) {
            if (catalog.has(rows)) {
                for (JsonElement e : catalog.getAsJsonArray(rows)) {
                    Feature f = read(e.getAsJsonObject());
                    all.put(f.id(), f);
                }
            }
        }
    }

    private static Feature read(JsonObject m) {
        String id = ModuleSet.str(m, "id");
        return new Feature(id, ModuleSet.str(m, "name"), ModuleSet.str(m, "category"), ModuleSet.str(m, "blurb"),
                ModuleSet.list(m, "parts"), ModuleSet.list(m, "cheatParts"), ModuleSet.list(m, "requires"),
                ModuleSet.bool(m, "always"), "feature".equals(ModuleSet.str(m, "kind"))
                && (RemoveFor20.ACTIVE || !BEFORE_20_HIDDEN.contains(id)));
    }

    /** A new feature this jar's catalog does not know yet. */
    static Feature unknown(String id, String name) {
        return new Feature(id, name, "", "", List.of(), List.of(), List.of(), false, true);
    }

    /** Every listed feature: by category, the cheat-only ones of a category after the rest. Empty without a catalog. */
    public List<Feature> listed() {
        List<Feature> out = new ArrayList<>();
        for (String category : ModuleSet.CATEGORIES) {
            for (boolean cheat : new boolean[]{false, true}) {
                all.values().stream().filter(f -> f.listed() && f.category().equals(category) && f.cheatOnly() == cheat)
                        .sorted((a, b) -> a.name().compareToIgnoreCase(b.name())).forEach(out::add);
            }
        }
        return out;
    }

    /** {@code ids}, what is always there, and everything they need; an id no module has stays in. */
    public Set<String> closure(Collection<String> ids) {
        Set<String> out = new LinkedHashSet<>();
        ids.forEach(id -> add(id, out));
        all.values().stream().filter(Feature::always).forEach(f -> add(f.id(), out));
        return out;
    }

    private void add(String id, Set<String> out) {
        Feature f = all.get(id);
        if (out.add(id) && f != null) {
            f.requires().forEach(r -> add(r, out));
        }
    }

    public Feature get(String id) {
        return all.get(id);
    }
}
