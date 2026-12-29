package com.killer560.hub.pricetooltip;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.Backoff;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModNet;
import com.killer560.hub.util.ModPaths;
import org.slf4j.Logger;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Every price and item fact the Price Tooltip reads, fetched off the render thread and swapped in as immutable maps, so a tooltip
 * only does lookups. Keyless sources: Hypixel's items resource (12 h) and Bazaar, hysky.de lowest BINs and averages, and Coflnet's
 * list as the lowest-BIN fallback. Refreshes while the feature is on and a tooltip asked in the last 15 minutes; the last good copy is
 * cached on disk (left out of profiles). URLs resolve through ModNet.url at fetch time so a harness can fake a service.
 */
public final class PriceData {

    private static final Logger LOGGER = ModLog.get("killer560smod-pricetooltip");

    static final String ITEMS_URL = "https://api.hypixel.net/v2/resources/skyblock/items";
    static final String BAZAAR_URL = "https://api.hypixel.net/v2/skyblock/bazaar";
    static final String LBIN_URL = "https://hysky.de/api/auctions/lowestbins";
    static final String AVG_URL = "https://hysky.de/api/auctions/lowestbins/average?days=";
    static final String COFL_URL = "https://sky.coflnet.com/api/prices/neu";

    private static final long ITEMS_TTL_MS = 12L * 60 * 60 * 1000;
    private static final long IDLE_AFTER_MS = 15L * 60 * 1000;
    /** Wait after a first failed fetch, doubled by each further one ({@link Backoff}): up to the refresh period for the
     *  prices, up to this for the items resource. */
    private static final long RETRY_MS = 60_000L;
    private static final long ITEMS_RETRY_MAX_MS = 60 * 60_000L;
    private static final Path CACHE_DIR = ModPaths.config("killer560smod-pricetooltip-cache");
    private static final Gson GSON = new Gson();

    /** One cost of a star or a gemstone slot: {@code coins}, or {@code amount} of {@code itemId}. */
    public record Cost(String itemId, int amount, double coins) {
    }

    /** One gemstone slot of an item, in Hypixel's order (the n-th slot of a type is {@code TYPE_n}). */
    public record GemSlot(String type, List<Cost> costs) {
    }

    /** An accessory's display name and base rarity (Hypixel leaves {@code tier} out for COMMON), Hypixel's own text on how
     *  it is obtained (raw; null when it has none) and what it requires ("Spider Slayer 7"; empty when nothing). */
    public record Accessory(String name, String tier, boolean rift, boolean soulbound, boolean noRecomb, String obtainment,
                            String needs) {
        public Accessory(String name, String tier) {
            this(name, tier, false, false, false, null, "");
        }
    }

    /** Facts about one item id from the items resource; {@code accessory} is null for anything not an accessory, {@code cosmetic} is
     *  Hypixel's own category (loose skins and displays). */
    public record ItemInfo(Double npcPrice, String museumCategory, List<String> museumSets, String museumParent,
                           List<List<Cost>> upgradeCosts, List<GemSlot> gemSlots, Accessory accessory, boolean cosmetic) {
    }

    private static volatile Map<String, ItemInfo> items = Map.of();
    private static volatile Map<String, Double> bazaarBuy = Map.of();
    private static volatile Map<String, Double> bazaarSell = Map.of();
    private static volatile Map<String, Double> lowestBin = Map.of();
    private static volatile Map<String, Double> average1 = Map.of();
    private static volatile Map<String, Double> average3 = Map.of();

    private static final AtomicLong GENERATION = new AtomicLong();
    private static volatile long itemsFetchedAt = 0;
    private static volatile long pricesFetchedAt = 0;
    private static final Part ITEMS = new Part(PriceData::fetchItems, () -> ITEMS_RETRY_MAX_MS);
    private static final Part PRICES = new Part(PriceData::fetchPrices, PriceData::periodMs);
    private static volatile long lastUseAt = 0;
    /** Last use by a feature that needs prices with the Price Tooltip off (the AH Price Buttons). */
    private static volatile long lastOtherUseAt = 0;
    private static final AtomicBoolean refreshing = new AtomicBoolean();
    private static final AtomicBoolean started = new AtomicBoolean();

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static final ScheduledExecutorService EXEC = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-pricetooltip");
        t.setDaemon(true);
        return t;
    });

    private PriceData() {
    }


    /** Bumped whenever any map is swapped, so cached tooltip lines know to rebuild. */
    public static long generation() { return GENERATION.get(); }

    public static ItemInfo item(String id) { return id == null ? null : items.get(id); }

    /** Every item the items resource knows (id -> facts); replaced whole on a refresh, never changed in place. */
    public static Map<String, ItemInfo> items() { return items; }

    public static Double bazaarBuy(String id) { return id == null ? null : bazaarBuy.get(id); }

    public static Double bazaarSell(String id) { return id == null ? null : bazaarSell.get(id); }

    public static boolean isBazaarProduct(String id) {
        return id != null && (bazaarBuy.containsKey(id) || bazaarSell.containsKey(id));
    }

    public static Double lowestBin(String key) { return key == null ? null : lowestBin.get(key); }

    public static Double average(String key, int days) { return key == null ? null : (days <= 1 ? average1 : average3).get(key); }

    /** What one unit of {@code id} costs to buy for Est. Item Value: Bazaar instant-buy, else instant-sell, else lowest BIN, else the average; 0 when unknown. */
    public static double unitPrice(String id) {
        if (id == null || id.isEmpty()) return 0;
        Pricing mode = MODE.get();
        if (mode == Pricing.NPC_SELL) {
            ItemInfo info = items.get(id);
            return info == null || info.npcPrice() == null ? 0 : info.npcPrice();
        }
        Double v = null;
        for (Map<String, Double> m : mode == Pricing.INSTANT_SELL ? List.of(bazaarSell, lowestBin, average3, bazaarBuy)
                : mode == Pricing.AVERAGE_BIN ? List.of(average3, lowestBin, bazaarBuy, bazaarSell)
                : List.of(bazaarBuy, bazaarSell, lowestBin, average3)) {
            v = m.get(id);
            if (v != null && v > 0) return v;
        }
        return 0;
    }

    /** How unitPrice values things on the calling thread (the Profile Viewer's networth sets it while it calculates). */
    public enum Pricing {
        ITEM_VALUE("Est. Item Value"), INSTANT_SELL("Instant Sell"), AVERAGE_BIN("Average BIN"), NPC_SELL("NPC Sell");

        public final String label;

        Pricing(String label) {
            this.label = label;
        }
    }

    private static final ThreadLocal<Pricing> MODE = ThreadLocal.withInitial(() -> Pricing.ITEM_VALUE);

    public static Pricing pricing() { return MODE.get(); }

    /** Sets this thread's pricing; returns the one to put back in a finally. */
    public static Pricing usePricing(Pricing m) {
        Pricing old = MODE.get();
        MODE.set(m == null ? Pricing.ITEM_VALUE : m);
        return old;
    }

    public static int bazaarCount() { return bazaarBuy.size(); }

    public static int lowestBinCount() { return lowestBin.size(); }

    public static long pricesFetchedAt() { return pricesFetchedAt; }

    public static boolean isRefreshing() { return refreshing.get(); }

    /** What the last try of either part could not fetch, or null. */
    public static String lastError() {
        String i = ITEMS.error;
        String p = PRICES.error;
        return i == null ? p : p == null ? i : i + "; " + p;
    }


    /** Called by every tooltip that wants a price: notes the use and the first time loads the disk cache and starts the refresh loop. Never blocks. */
    public static void touch() {
        lastUseAt = System.currentTimeMillis();
        if (started.compareAndSet(false, true)) {
            EXEC.execute(() -> {
                loadDiskCache();
                maybeRefresh();
            });
            EXEC.scheduleWithFixedDelay(PriceData::maybeRefresh, 30, 30, TimeUnit.SECONDS);
        }
    }

    /** {@link #touch()} for another feature (the AH Price Buttons): keeps the loop fetching for IDLE_AFTER_MS with the tooltip off. */
    public static void touchFromOtherFeature() {
        lastOtherUseAt = System.currentTimeMillis();
        touch();
    }

    private static void maybeRefresh() {
        try {
            PriceTooltipConfig cfg = PriceTooltipConfig.getInstance();
            long now = System.currentTimeMillis();
            boolean tooltipWants = cfg.isEnabledRaw() && now - lastUseAt <= IDLE_AFTER_MS;
            if (!tooltipWants && now - lastOtherUseAt > IDLE_AFTER_MS) return;
            boolean pricesDue = now - pricesFetchedAt >= periodMs() && now >= PRICES.retryAt;
            boolean itemsDue = now - itemsFetchedAt >= ITEMS_TTL_MS && now >= ITEMS.retryAt;
            if (pricesDue || itemsDue) {
                refresh(pricesDue, itemsDue);
            }
        } catch (Throwable t) {
            LOGGER.warn("[PriceTooltip] refresh check failed: {}", t.toString());
        }
    }

    /** Asks for a refresh on the background thread now (the tab's Refresh button). */
    public static void refreshAsync() {
        touch();
        EXEC.execute(() -> refreshNow(System.currentTimeMillis() - itemsFetchedAt >= ITEMS_TTL_MS || items.isEmpty()));
    }

    /** Fetches everything on the CALLING thread; true when at least one source answered. Never call it on the render thread. */
    public static boolean refreshNow(boolean includeItems) {
        return refresh(true, includeItems);
    }

    private static boolean refresh(boolean prices, boolean includeItems) {
        if (!refreshing.compareAndSet(false, true)) return false;
        try {
            boolean gotItems = includeItems && ITEMS.fetch();
            boolean gotPrices = prices && PRICES.fetch();
            if (gotItems || gotPrices) {
                GENERATION.incrementAndGet();
                saveDiskCache(gotPrices, gotItems);
            }
            String failed = lastError();
            LOGGER.info("[PriceTooltip] refresh: {} items, {} bazaar, {} BIN, {} avg{}", items.size(), bazaarBuy.size(),
                    lowestBin.size(), average3.size(), failed == null ? "" : " (failed: " + failed + ")");
            return gotItems || gotPrices;
        } finally {
            refreshing.set(false);
        }
    }

    /** What fails and is tried again on its own: while only the items resource is down, the prices are not fetched with
     *  every try of it. Fetched only while {@link #refreshing} is held. */
    private static final class Part {
        private final Predicate<List<String>> source;
        private final LongSupplier maxRetryMs;
        private int failures;
        private volatile long retryAt;
        private volatile String error;

        Part(Predicate<List<String>> source, LongSupplier maxRetryMs) {
            this.source = source;
            this.maxRetryMs = maxRetryMs;
        }

        boolean fetch() {
            List<String> errors = new ArrayList<>();
            boolean got = false;
            try {
                got = source.test(errors);
            } catch (Throwable t) {
                errors.add(t.toString());
            }
            set(got ? 0 : failures + 1, errors.isEmpty() ? null : String.join("; ", errors));
            return got;
        }

        void set(int failures, String error) {
            this.failures = failures;
            this.error = error;
            retryAt = failures == 0 ? 0 : System.currentTimeMillis() + Backoff.ms(failures, RETRY_MS, maxRetryMs.getAsLong());
        }
    }

    private static long periodMs() {
        return PriceTooltipConfig.getInstance().getRefreshMinutes() * 60_000L;
    }

    private static boolean fetchItems(List<String> errors) {
        JsonObject root = getJson(ModNet.url("hypixel", ITEMS_URL), errors, "items");
        if (root == null || !root.has("items") || !root.get("items").isJsonArray()) return false;
        Map<String, ItemInfo> parsed = parseItems(root.getAsJsonArray("items"));
        if (parsed.isEmpty()) return false;
        items = parsed;
        itemsFetchedAt = System.currentTimeMillis();
        return true;
    }

    /** Bazaar, lowest BINs and averages; true when at least one of them answered. */
    private static boolean fetchPrices(List<String> errors) {
        boolean any = false;
        JsonObject bz = getJson(ModNet.url("hypixel", BAZAAR_URL), errors, "bazaar");
        if (bz != null && bz.has("products") && bz.get("products").isJsonObject()) {
            Map<String, Double> buy = new HashMap<>();
            Map<String, Double> sell = new HashMap<>();
            for (Map.Entry<String, JsonElement> e : bz.getAsJsonObject("products").entrySet()) {
                if (!e.getValue().isJsonObject()) continue;
                JsonElement qsEl = e.getValue().getAsJsonObject().get("quick_status");
                if (qsEl == null || !qsEl.isJsonObject()) continue;
                JsonObject qs = qsEl.getAsJsonObject();
                buy.put(e.getKey(), num(qs.get("buyPrice")));
                sell.put(e.getKey(), num(qs.get("sellPrice")));
            }
            if (!buy.isEmpty()) {
                bazaarBuy = Collections.unmodifiableMap(buy);
                bazaarSell = Collections.unmodifiableMap(sell);
                any = true;
            }
        }
        Map<String, Double> lbin = flatMap(getJson(ModNet.url("hysky", LBIN_URL), errors, "lowest BIN"));
        if (lbin.isEmpty()) {
            lbin = fromNeu(flatMap(getJson(ModNet.url("coflnet", COFL_URL), errors, "lowest BIN (Coflnet)")));
        }
        if (!lbin.isEmpty()) {
            lowestBin = lbin;
            any = true;
        }
        Map<String, Double> a3 = flatMap(getJson(ModNet.url("hysky", AVG_URL + 3), errors, "3 day average"));
        if (!a3.isEmpty()) {
            average3 = a3;
            any = true;
        }
        if (PriceTooltipConfig.getInstance().getAverageDays() <= 1) {
            Map<String, Double> a1 = flatMap(getJson(ModNet.url("hysky", AVG_URL + 1), errors, "1 day average"));
            if (!a1.isEmpty()) {
                average1 = a1;
                any = true;
            }
        }
        if (any) {
            pricesFetchedAt = System.currentTimeMillis();
        }
        return any;
    }

    /** Hypixel's raw items array (or the cache's copy of the fields kept) to {@link ItemInfo}s. */
    static Map<String, ItemInfo> parseItems(JsonArray array) {
        Map<String, ItemInfo> out = new java.util.LinkedHashMap<>(); // Hypixel's order: the Profile Viewer's Museum lists by it
        for (JsonElement el : array) {
            if (!el.isJsonObject()) continue;
            JsonObject it = el.getAsJsonObject();
            String id = str(it, "id");
            if (id == null) continue;
            Double npc = it.has("npc_sell_price") ? num(it.get("npc_sell_price")) : null;
            String museumCat = null;
            List<String> sets = List.of();
            String museumParent = null;
            JsonObject md = obj(it, "museum_data");
            if (md != null) {
                museumCat = str(md, "category");
                JsonObject par = obj(md, "parent");
                museumParent = par == null ? null : str(par, id);
                JsonObject asd = obj(md, "armor_set_donation_xp");
                if (asd != null && !asd.isEmpty()) {
                    sets = List.copyOf(asd.keySet());
                }
            }
            List<List<Cost>> upgrades = List.of();
            if (it.has("upgrade_costs") && it.get("upgrade_costs").isJsonArray()) {
                List<List<Cost>> list = new ArrayList<>();
                for (JsonElement star : it.getAsJsonArray("upgrade_costs")) {
                    list.add(costs(star));
                }
                upgrades = List.copyOf(list);
            }
            List<GemSlot> slots = List.of();
            if (it.has("gemstone_slots") && it.get("gemstone_slots").isJsonArray()) {
                List<GemSlot> list = new ArrayList<>();
                for (JsonElement s : it.getAsJsonArray("gemstone_slots")) {
                    if (s.isJsonObject()) {
                        list.add(new GemSlot(str(s.getAsJsonObject(), "slot_type"), costs(s.getAsJsonObject().get("costs"))));
                    }
                }
                slots = List.copyOf(list);
            }
            Accessory acc = "ACCESSORY".equals(str(it, "category"))
                    ? new Accessory(str(it, "name"), str(it, "tier") == null ? "COMMON" : str(it, "tier"),
                    "RIFT".equals(str(it, "origin")), it.has("soulbound"), "false".equals(str(it, "can_recombobulate")),
                    str(it, "obtainment"), needs(it)) : null;
            boolean cosmetic = "COSMETIC".equals(str(it, "category"));
            if (npc == null && museumCat == null && upgrades.isEmpty() && slots.isEmpty() && acc == null && !cosmetic) continue;
            out.put(id, new ItemInfo(npc, museumCat, sets, museumParent, upgrades, slots, acc, cosmetic));
        }
        return Collections.unmodifiableMap(out);
    }

    /** "Spider Slayer 7" from Hypixel's requirements, or the cache's copy of that text. */
    private static String needs(JsonObject it) {
        if (it.has("needs")) return str(it, "needs");
        if (!it.has("requirements") || !it.get("requirements").isJsonArray()) return "";
        List<String> out = new ArrayList<>();
        for (JsonElement el : it.getAsJsonArray("requirements")) {
            JsonObject r = el.isJsonObject() ? el.getAsJsonObject() : new JsonObject();
            String boss = str(r, "slayer_boss_type");
            if (boss != null && !boss.isEmpty()) {
                out.add(Character.toUpperCase(boss.charAt(0)) + boss.substring(1) + " Slayer " + str(r, "level"));
            } else if ("HEART_OF_THE_MOUNTAIN".equals(str(r, "type"))) {
                out.add("Heart of the Mountain " + str(r, "tier"));
            }
        }
        return String.join(", ", out);
    }

    private static List<Cost> costs(JsonElement el) {
        if (el == null || !el.isJsonArray()) return List.of();
        List<Cost> out = new ArrayList<>();
        for (JsonElement c : el.getAsJsonArray()) {
            if (!c.isJsonObject()) continue;
            JsonObject o = c.getAsJsonObject();
            String type = str(o, "type");
            int amount = o.has("amount") ? (int) num(o.get("amount")) : 1;
            if ("ESSENCE".equals(type)) {
                String ess = str(o, "essence_type");
                if (ess != null) {
                    out.add(new Cost("ESSENCE_" + ess, amount, 0));
                }
            } else if ("ITEM".equals(type)) {
                String item = str(o, "item_id");
                if (item != null) {
                    out.add(new Cost(item, amount, 0));
                }
            } else if ("COINS".equals(type)) {
                out.add(new Cost(null, 0, num(o.get("coins"))));
            }
        }
        return List.copyOf(out);
    }

    /** The reference ids (Coflnet) to the hysky form for the keys that differ: {@code GOLDEN_DRAGON;4} -> {@code LVL_1_LEGENDARY_GOLDEN_DRAGON}. */
    static Map<String, Double> fromNeu(Map<String, Double> neu) {
        if (neu.isEmpty()) return neu;
        String[] tiers = {"COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC"};
        Map<String, Double> out = new HashMap<>();
        for (Map.Entry<String, Double> e : neu.entrySet()) {
            String k = e.getKey();
            int semi = k.indexOf(';');
            if (semi > 0) {
                try {
                    int tier = Integer.parseInt(k.substring(semi + 1));
                    if (tier >= 0 && tier < tiers.length) {
                        out.put("LVL_1_" + tiers[tier] + "_" + k.substring(0, semi), e.getValue());
                    }
                } catch (NumberFormatException ignored) {
                    // Not a pet key.
                }
            } else {
                out.put(k, e.getValue());
            }
        }
        return Collections.unmodifiableMap(out);
    }

    private static Map<String, Double> flatMap(JsonObject json) {
        if (json == null) return Map.of();
        Map<String, Double> out = new HashMap<>();
        for (Map.Entry<String, JsonElement> e : json.entrySet()) {
            JsonElement v = e.getValue();
            if (v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber()) {
                double d = v.getAsDouble();
                if (d > 0) {
                    out.put(e.getKey(), d);
                }
            }
        }
        return Collections.unmodifiableMap(out);
    }

    private static JsonObject getJson(String url, List<String> errors, String what) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(30))
                    .header("User-Agent", "Killer560sMod-PriceTooltip/1.0")
                    .GET().build();
            HttpResponse<String> res = ModNet.send(HTTP, req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() / 100 != 2) {
                errors.add(what + " HTTP " + res.statusCode());
                return null;
            }
            JsonElement el = JsonParser.parseString(res.body());
            return el.isJsonObject() ? el.getAsJsonObject() : null;
        } catch (Exception e) {
            errors.add(what + " " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static JsonObject obj(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    private static double num(JsonElement e) {
        try {
            return e == null || !e.isJsonPrimitive() ? 0 : e.getAsDouble();
        } catch (Exception ex) {
            return 0;
        }
    }


    private static void saveDiskCache(boolean pricesToo, boolean itemsToo) {
        try {
            Files.createDirectories(CACHE_DIR);
            if (pricesToo) {
                JsonObject prices = new JsonObject();
                prices.addProperty("fetchedAt", pricesFetchedAt);
                prices.add("bazaarBuy", GSON.toJsonTree(bazaarBuy));
                prices.add("bazaarSell", GSON.toJsonTree(bazaarSell));
                prices.add("lowestBin", GSON.toJsonTree(lowestBin));
                prices.add("average1", GSON.toJsonTree(average1));
                prices.add("average3", GSON.toJsonTree(average3));
                write(CACHE_DIR.resolve("prices.json"), GSON.toJson(prices));
            }
            if (itemsToo) {
                JsonObject wrap = new JsonObject();
                wrap.addProperty("fetchedAt", itemsFetchedAt);
                JsonArray arr = new JsonArray();
                for (Map.Entry<String, ItemInfo> e : items.entrySet()) {
                    arr.add(toRaw(e.getKey(), e.getValue()));
                }
                wrap.add("items", arr);
                write(CACHE_DIR.resolve("items.json"), GSON.toJson(wrap));
            }
        } catch (Exception e) {
            LOGGER.warn("[PriceTooltip] could not write the price cache: {}", e.toString());
        }
    }

    /** Back to Hypixel's own shape, so the cache goes through {@link #parseItems} like a live answer. */
    private static JsonObject toRaw(String id, ItemInfo info) {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        if (info.npcPrice() != null) {
            o.addProperty("npc_sell_price", info.npcPrice());
        }
        if (info.accessory() != null) {
            o.addProperty("category", "ACCESSORY");
            o.addProperty("name", info.accessory().name());
            o.addProperty("tier", info.accessory().tier());
            if (info.accessory().rift()) {
                o.addProperty("origin", "RIFT");
            }
            if (info.accessory().soulbound()) {
                o.addProperty("soulbound", true);
            }
            if (info.accessory().noRecomb()) {
                o.addProperty("can_recombobulate", false);
            }
            if (info.accessory().obtainment() != null) {
                o.addProperty("obtainment", info.accessory().obtainment());
            }
            o.addProperty("needs", info.accessory().needs());
        }
        if (info.cosmetic()) {
            o.addProperty("category", "COSMETIC");
        }
        if (info.museumCategory() != null) {
            JsonObject md = new JsonObject();
            md.addProperty("category", info.museumCategory());
            if (info.museumParent() != null) {
                JsonObject par = new JsonObject();
                par.addProperty(id, info.museumParent());
                md.add("parent", par);
            }
            if (!info.museumSets().isEmpty()) {
                JsonObject sets = new JsonObject();
                for (String s : info.museumSets()) {
                    sets.addProperty(s, 1);
                }
                md.add("armor_set_donation_xp", sets);
            }
            o.add("museum_data", md);
        }
        if (!info.upgradeCosts().isEmpty()) {
            JsonArray stars = new JsonArray();
            for (List<Cost> star : info.upgradeCosts()) {
                stars.add(rawCosts(star));
            }
            o.add("upgrade_costs", stars);
        }
        if (!info.gemSlots().isEmpty()) {
            JsonArray slots = new JsonArray();
            for (GemSlot s : info.gemSlots()) {
                JsonObject so = new JsonObject();
                so.addProperty("slot_type", s.type());
                so.add("costs", rawCosts(s.costs()));
                slots.add(so);
            }
            o.add("gemstone_slots", slots);
        }
        return o;
    }

    private static JsonArray rawCosts(List<Cost> costs) {
        JsonArray arr = new JsonArray();
        for (Cost c : costs) {
            JsonObject co = new JsonObject();
            if (c.itemId() == null) {
                co.addProperty("type", "COINS");
                co.addProperty("coins", c.coins());
            } else if (c.itemId().startsWith("ESSENCE_")) {
                co.addProperty("type", "ESSENCE");
                co.addProperty("essence_type", c.itemId().substring("ESSENCE_".length()));
                co.addProperty("amount", c.amount());
            } else {
                co.addProperty("type", "ITEM");
                co.addProperty("item_id", c.itemId());
                co.addProperty("amount", c.amount());
            }
            arr.add(co);
        }
        return arr;
    }

    private static void write(Path file, String text) throws Exception {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, text, StandardCharsets.UTF_8);
        Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private static void loadDiskCache() {
        try {
            Path itemsFile = CACHE_DIR.resolve("items.json");
            if (items.isEmpty() && Files.isRegularFile(itemsFile)) {
                JsonObject wrap = JsonParser.parseString(Files.readString(itemsFile, StandardCharsets.UTF_8)).getAsJsonObject();
                if (wrap.has("items") && wrap.get("items").isJsonArray()) {
                    items = parseItems(wrap.getAsJsonArray("items"));
                    // A list saved by an older version lacks the accessories' Rift origin, how they are obtained or the cosmetic
                    // category: it serves until the next pass fetches it again.
                    boolean complete = items.values().stream().anyMatch(i -> i.accessory() != null && i.accessory().rift())
                            && items.values().stream().anyMatch(i -> i.accessory() != null && i.accessory().obtainment() != null)
                            && items.values().stream().anyMatch(ItemInfo::cosmetic);
                    itemsFetchedAt = complete ? (long) num(wrap.get("fetchedAt")) : 0;
                }
            }
            Path pricesFile = CACHE_DIR.resolve("prices.json");
            if (lowestBin.isEmpty() && Files.isRegularFile(pricesFile)) {
                JsonObject p = JsonParser.parseString(Files.readString(pricesFile, StandardCharsets.UTF_8)).getAsJsonObject();
                bazaarBuy = flatMap(obj(p, "bazaarBuy"));
                bazaarSell = flatMap(obj(p, "bazaarSell"));
                lowestBin = flatMap(obj(p, "lowestBin"));
                average1 = flatMap(obj(p, "average1"));
                average3 = flatMap(obj(p, "average3"));
                pricesFetchedAt = (long) num(p.get("fetchedAt"));
            }
            GENERATION.incrementAndGet();
        } catch (Exception e) {
            LOGGER.warn("[PriceTooltip] price cache unreadable, refetching: {}", e.toString());
        }
    }


    /** Testkit: forget every price and fact (memory only), so a case starts from nothing. */
    public static void clearForTest() {
        items = Map.of();
        bazaarBuy = Map.of();
        bazaarSell = Map.of();
        lowestBin = Map.of();
        average1 = Map.of();
        average3 = Map.of();
        itemsFetchedAt = 0;
        pricesFetchedAt = 0;
        ITEMS.set(0, null);
        PRICES.set(0, null);
        GENERATION.incrementAndGet();
    }

    /** Testkit: start the loop with no disk cache read, so a case's fakes are the only source. */
    public static void markStartedForTest() { started.set(true); }
}
