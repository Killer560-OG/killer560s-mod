package com.killer560.hub.accadvisor;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ModLog;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * How accessories are made, and what that costs: the bundled table {@code accessories/recipes.json} (written by
 * {@code tools/accessories/recipes.py}) and every way to get one accessory from the lower tier already owned. Pure once
 * loaded; {@link #load()} reads the table and runs off the render thread.
 */
public final class AccessoryRecipes {

    /** One way to make it: {@code kind} is Craft, Forge or Shop, {@code inputs} what {@code makes} of it take. */
    public record Recipe(String kind, Map<String, Integer> inputs, int makes, String needs) {
    }

    /** One way to get an accessory: {@code used} is the owned lower tier it uses up (null: none, or the way there ends at
     *  the Forge or a shop, where a recombobulation is not assumed to survive). */
    public record Quote(double coins, String source, String used, String needs) {
    }

    private static final String COIN = "SKYBLOCK_COIN";
    private static final int MAX_DEPTH = 7;

    private static volatile Map<String, List<Recipe>> all = Map.of();

    private AccessoryRecipes() {
    }

    public static Map<String, List<Recipe>> all() {
        return all;
    }

    public static void load() {
        if (!all.isEmpty()) {
            return;
        }
        try (InputStream in = AccessoryRecipes.class.getResourceAsStream("/assets/killer560smod/accessories/recipes.json")) {
            all = parse(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            ModLog.get("killer560smod-accadvisor").error("[AccessoryAdvisor] recipe table unreadable", e);
        }
    }

    private static Map<String, List<Recipe>> parse(Reader reader) {
        Map<String, List<Recipe>> out = new HashMap<>();
        for (Map.Entry<String, JsonElement> e : JsonParser.parseReader(reader).getAsJsonObject().entrySet()) {
            List<Recipe> rows = new ArrayList<>();
            for (JsonElement el : e.getValue().getAsJsonArray()) {
                JsonArray r = el.getAsJsonArray();
                Map<String, Integer> inputs = new HashMap<>();
                r.get(1).getAsJsonObject().entrySet().forEach(i -> inputs.put(i.getKey(), i.getValue().getAsInt()));
                rows.add(new Recipe(r.get(0).getAsString(), Map.copyOf(inputs), r.get(2).getAsInt(), r.get(3).getAsString()));
            }
            out.put(e.getKey(), List.copyOf(rows));
        }
        return Map.copyOf(out);
    }

    /**
     * Every priced way to get {@code id}: bought as it is (never when {@code soulbound}) and one per recipe. {@code have}
     * holds the owned members of its own family; one of each is free as an ingredient. A shop only sells a soulbound
     * accessory to a player who earned it (trophy fishing, dark auctions, ...), so those are not quoted.
     */
    static List<Quote> quotes(String id, Set<String> have, Map<String, List<Recipe>> recipes, ToDoubleFunction<String> price,
                              Predicate<String> soulbound, int depth) {
        List<Quote> out = new ArrayList<>(2);
        boolean bound = soulbound.test(id);
        double market = bound ? 0 : price.applyAsDouble(id);
        if (market > 0) {
            out.add(new Quote(market, "", null, ""));
        }
        if (depth >= MAX_DEPTH) {
            return out;
        }
        for (Recipe r : recipes.getOrDefault(id, List.of())) {
            if (bound && "Shop".equals(r.kind())) {
                continue;
            }
            double total = 0;
            String used = null;
            for (Map.Entry<String, Integer> in : r.inputs().entrySet()) {
                int n = in.getValue();
                if (have.contains(in.getKey())) {
                    used = in.getKey();
                    n--;
                } else if (!have.isEmpty() && recipes.containsKey(in.getKey())) {
                    // The first one may use up the owned lower tier; the rest are made from nothing.
                    Quote first = cheapest(in.getKey(), have, recipes, price, soulbound, depth + 1);
                    if (first == null) {
                        total = -1;
                        break;
                    }
                    total += first.coins();
                    used = first.used() != null ? first.used() : used;
                    n--;
                }
                if (n <= 0) {
                    continue;
                }
                double each = unit(in.getKey(), recipes, price, soulbound, depth + 1);
                if (each <= 0) {
                    total = -1;
                    break;
                }
                total += each * n;
            }
            if (total >= 0) {
                out.add(new Quote(total / r.makes(), r.kind(), "Craft".equals(r.kind()) ? used : null, r.needs()));
            }
        }
        return out;
    }

    /** One {@code id} bought or made from nothing; 0 when it has no price. */
    private static double unit(String id, Map<String, List<Recipe>> recipes, ToDoubleFunction<String> price,
                               Predicate<String> soulbound, int depth) {
        if (COIN.equals(id)) {
            return 1;
        }
        if (!recipes.containsKey(id)) {
            return soulbound.test(id) ? 0 : price.applyAsDouble(id);
        }
        Quote q = cheapest(id, Set.of(), recipes, price, soulbound, depth);
        return q == null ? 0 : q.coins();
    }

    private static Quote cheapest(String id, Set<String> have, Map<String, List<Recipe>> recipes,
                                  ToDoubleFunction<String> price, Predicate<String> soulbound, int depth) {
        Quote best = null;
        for (Quote q : quotes(id, have, recipes, price, soulbound, depth)) {
            if (best == null || q.coins() < best.coins()) {
                best = q;
            }
        }
        return best;
    }
}
