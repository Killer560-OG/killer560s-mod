package com.killer560.hub.lowball;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.relay.RelayEndpoint;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModNet;
import com.mojang.serialization.JsonOps;
import net.minecraft.nbt.CompoundTag;
import org.slf4j.Logger;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.ToDoubleFunction;

/**
 * Recent sales of one item from the relay ({@code GET /sales}), for {@link RealSales}: the same recombobulation and stars
 * within one. Never blocks: a caller gets what is here, and a missing or old answer is asked for in the background.
 */
final class RecentSales {

    private static final Logger LOGGER = ModLog.get("killer560smod-lowball");
    /** Fewer sales than this say less than the base price does. */
    private static final int ENOUGH = 3;
    private static final long FRESH_MS = 10 * 60_000L;
    private static final int MAX_ITEMS = 128;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();

    private record Sale(double price, CompoundTag tag) {
    }

    private static final class Held {
        volatile List<Sale> sales = List.of();
        CompletableFuture<?> answer;
        long askedAt;
        List<Sale> used;
        /** {@link PriceData#generation} the base was worked out on: the upgrades' worth moves with it. */
        long prices;
        double base;
    }

    private static final Map<String, Held> CACHE = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Held> eldest) {
            return size() > MAX_ITEMS;
        }
    };
    /** A relay that is old (no such route) or unreachable is left alone until this. */
    private static volatile long downUntil;
    private static volatile int generation;

    private RecentSales() {
    }

    /** Changes when an answer arrives, for what keeps a value it worked out. */
    static int generation() {
        return generation;
    }

    /**
     * The median, over the recent sales like this item, of what was paid above the upgrades' worth ({@code upgrades} of a
     * sold item's tag); 0 with too few sales or none here yet.
     */
    static synchronized double base(CompoundTag tag, ToDoubleFunction<CompoundTag> upgrades) {
        String id = tag.getStringOr("id", "");
        Held e = entry(tag);
        if (e == null) {
            return 0;
        }
        List<Sale> sales = e.sales;
        if (sales != e.used || PriceData.generation() != e.prices) {
            e.used = sales;
            e.prices = PriceData.generation();
            e.base = 0;
            if (sales.size() >= ENOUGH) {
                sales.forEach(s -> s.tag().putString("id", id));
                double[] paid = sales.stream().mapToDouble(s -> s.price() - upgrades.applyAsDouble(s.tag())).sorted().toArray();
                e.base = (paid[(paid.length - 1) / 2] + paid[paid.length / 2]) / 2;
            }
        }
        return Math.max(0, e.base);
    }

    /** Done once the sales {@link #base} asked for are here or are not coming; asks for nothing itself. */
    static synchronized CompletableFuture<?> ready(CompoundTag tag) {
        String query = query(tag);
        Held e = query == null ? null : CACHE.get(query);
        return e == null || e.answer == null ? CompletableFuture.completedFuture(null) : e.answer.copy();
    }

    private static Held entry(CompoundTag tag) {
        String query = query(tag);
        if (query == null) {
            return null;
        }
        Held e = CACHE.computeIfAbsent(query, k -> new Held());
        long now = System.currentTimeMillis();
        if (now - e.askedAt > FRESH_MS && now >= downUntil) {
            e.askedAt = now;
            e.answer = ask(query, e);
        }
        return e;
    }

    private static String query(CompoundTag tag) {
        String id = tag.getStringOr("id", "");
        if (id.isEmpty() || id.equals("PET")) {
            return null;
        }
        if (tag.getIntOr("is_shiny", 0) > 0) {
            id = "SHINY_" + id;
        }
        int stars = tag.getIntOr("upgrade_level", 0);
        if (stars <= 0) {
            stars = tag.getIntOr("dungeon_item_level", 0);
        }
        return "?id=" + URLEncoder.encode(id, StandardCharsets.UTF_8) + "&rec=" + (tag.getIntOr("rarity_upgrades", 0) > 0 ? 1 : 0)
                + "&lvl=" + stars;
    }

    static synchronized void clearForTest() {
        CACHE.clear();
        downUntil = 0;
    }

    private static CompletableFuture<?> ask(String query, Held e) {
        if (!RelayEndpoint.isUsable(RelayEndpoint.DEFAULT_BASE_URL)) {
            return CompletableFuture.completedFuture(null);
        }
        URI uri = URI.create(ModNet.url("sales-relay", RelayEndpoint.normalise(RelayEndpoint.DEFAULT_BASE_URL) + "/sales") + query);
        return ModNet.sendAsync(HTTP, HttpRequest.newBuilder(uri).timeout(TIMEOUT).build(), HttpResponse.BodyHandlers.ofString())
                .thenAccept(r -> {
                    if (r.statusCode() != 200) {
                        throw new IllegalStateException("HTTP " + r.statusCode());
                    }
                    e.sales = parse(r.body());
                    generation++;
                })
                .exceptionally(t -> {
                    downUntil = System.currentTimeMillis() + FRESH_MS;
                    e.askedAt = 0;
                    LOGGER.info("Recent sales unavailable, using the base price: {}", t.getMessage());
                    return null;
                });
    }

    private static List<Sale> parse(String body) {
        List<Sale> sales = new ArrayList<>();
        for (JsonElement s : JsonParser.parseString(body).getAsJsonObject().getAsJsonArray("sales")) {
            JsonObject o = s.getAsJsonObject();
            CompoundTag tag = CompoundTag.CODEC.parse(JsonOps.INSTANCE, o.get("x")).getOrThrow();
            sales.add(new Sale(o.get("p").getAsDouble(), tag));
        }
        return List.copyOf(sales);
    }
}
