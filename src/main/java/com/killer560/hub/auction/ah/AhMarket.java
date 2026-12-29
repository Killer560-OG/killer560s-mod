package com.killer560.hub.auction.ah;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.auction.AuctionListing;
import com.killer560.hub.profileviewer.item.LegacyItems;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModNet;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.pricetooltip.ItemKeys;
import com.killer560.hub.util.ItemNbt;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * An item's market for the unified AH, from Hypixel's public API off the render thread: lowest BIN and count per
 * SkyBlock id (each full scan), hourly lowest-BIN history (last 24), recent sales from {@code /v2/skyblock/auctions_ended}
 * (polled once a minute while the AH is in use, {@link #markInUse}, last 20 per id). History persists in {@code killer560smod-auction-history.json}.
 */
public final class AhMarket {

    private static final Logger LOGGER = ModLog.get("killer560smod-auctionhouse");
    private static final String ENDED_URL = ModNet.url("hypixel", "https://api.hypixel.net/v2/skyblock/auctions_ended");
    private static final Path HISTORY_PATH = ModPaths.config("killer560smod-auction-history.json");

    private static final long HOUR_MS = 3_600_000L;
    private static final int HISTORY_POINTS = 24;
    private static final int SALES_KEPT = 20;
    private static final long ENDED_POLL_MS = 60_000L;
    private static final long IN_USE_MS = 10 * 60_000L;
    private static final long SAVE_EVERY_MS = 10 * 60_000L;

    /** One price at a time. */
    public record Point(long atMs, long price) {
    }

    /** Lowest BIN and listing counts of one scan. */
    public record Stats(long lowestBin, int binCount, int auctionCount) {
    }

    private static volatile Map<String, Stats> stats = Map.of();
    /** Whether {@link #stats} is from a scan of this session: the disk cache's prices can be days old. */
    private static volatile boolean live;
    /** {@code <TIER>_<TYPE>} -> bare pets on BIN (no held item, no skin) by level, from the last scan. */
    private static volatile Map<String, PetBins> petBins = Map.of();

    /** Lowest BIN at each listed level of one pet kind, levels ascending. */
    public record PetBins(int[] levels, long[] prices) {
    }

    /** A real listing: the lowest BIN of a bare pet at {@code level}. */
    public record PetListing(int level, long price) {
    }
    /** id -> hourly lowest-BIN points, oldest first. Guarded by {@code AhMarket.class}. */
    private static final Map<String, ArrayDeque<Point>> BIN_HISTORY = new HashMap<>();
    /** id -> recent sales, oldest first. Guarded by {@code AhMarket.class}. */
    private static final Map<String, ArrayDeque<Point>> SALES = new HashMap<>();
    private static final Set<String> SEEN_ENDED = new HashSet<>();

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-auction-market");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicBoolean polling = new AtomicBoolean(false);
    private static volatile long lastUseMs;
    private static volatile long lastPollMs;
    private static volatile long lastSaveMs;
    private static volatile boolean loaded;
    private static volatile boolean dirty;
    /** The history file is there but could not be opened: it is left alone. */
    private static volatile boolean unread;

    private AhMarket() {
    }

    public static Stats stats(String skyblockId) {
        return skyblockId == null || skyblockId.isEmpty() ? null : stats.get(skyblockId);
    }

    public static long lowestBin(String skyblockId) {
        Stats s = stats(skyblockId);
        return s == null || s.binCount() == 0 ? -1 : s.lowestBin();
    }

    /** {@link #lowestBin} for something that acts on it: -1 while only an earlier session's prices are known. */
    public static long liveLowestBin(String skyblockId) {
        return live ? lowestBin(skyblockId) : -1;
    }

    /** The scan was dropped: every lowest BIN is unknown until the next one. History and sales stay. */
    public static void clear() {
        live = false;
        stats = Map.of();
        petBins = Map.of();
        com.killer560.hub.auction.MarketHooks.pricesChanged.run();
    }

    public static synchronized List<Point> binHistory(String skyblockId) {
        ArrayDeque<Point> d = skyblockId == null ? null : BIN_HISTORY.get(skyblockId);
        return d == null ? List.of() : List.copyOf(d);
    }

    public static synchronized List<Point> sales(String skyblockId) {
        ArrayDeque<Point> d = skyblockId == null ? null : SALES.get(skyblockId);
        return d == null ? List.of() : List.copyOf(d);
    }

    /** A finished scan (worker thread): rebuild lowest BIN per id and, when {@code fresh} (not the disk cache), add this hour's history point. */
    public static void onScan(List<AuctionListing> listings, boolean fresh) {
        ensureLoaded();
        Map<String, long[]> acc = new HashMap<>();
        for (AuctionListing l : listings) {
            if (l.skyblockId().isEmpty()) {
                continue;
            }
            long[] a = acc.computeIfAbsent(l.skyblockId(), k -> new long[]{Long.MAX_VALUE, 0, 0});
            if (l.bin()) {
                a[0] = Math.min(a[0], l.startingBid());
                a[1]++;
            } else {
                a[2]++;
            }
        }
        Map<String, Stats> out = new HashMap<>(acc.size() * 2);
        long now = System.currentTimeMillis();
        synchronized (AhMarket.class) {
            for (Map.Entry<String, long[]> e : acc.entrySet()) {
                long[] a = e.getValue();
                out.put(e.getKey(), new Stats(a[1] > 0 ? a[0] : -1, (int) a[1], (int) a[2]));
                if (fresh && a[1] > 0) {
                    addHourly(e.getKey(), now, a[0]);
                }
            }
            dirty = true;
        }
        stats = Map.copyOf(out);
        live = fresh;
        petBins = indexPets(listings);
        com.killer560.hub.auction.MarketHooks.pricesChanged.run();
        saveIfDue(now);
    }

    /** Lowest BIN per level of every bare pet (no held item or skin, so its price is the pet alone), worker thread. */
    static Map<String, PetBins> indexPets(List<AuctionListing> listings) {
        Map<String, long[]> acc = new HashMap<>();
        for (AuctionListing l : listings) {
            if (!l.bin() || !l.decoded() || l.petLevel() < 1 || l.petLevel() > 200 || !"PET".equals(l.skyblockId())) {
                continue;
            }
            CompoundTag tag = ItemNbt.view(l.icon());
            JsonObject info = tag == null ? null : ItemKeys.petInfo(tag);
            if (info == null || info.has("heldItem") || info.has("skin") || !info.has("type") || !info.has("tier")) {
                continue;
            }
            long[] byLevel = acc.computeIfAbsent(info.get("tier").getAsString() + "_" + info.get("type").getAsString(),
                    k -> new long[201]);
            long p = l.startingBid();
            if (p > 0 && (byLevel[l.petLevel()] == 0 || p < byLevel[l.petLevel()])) {
                byLevel[l.petLevel()] = p;
            }
        }
        Map<String, PetBins> out = new HashMap<>(acc.size() * 2);
        for (Map.Entry<String, long[]> e : acc.entrySet()) {
            long[] byLevel = e.getValue();
            int n = 0;
            for (long p : byLevel) {
                if (p > 0) n++;
            }
            int[] levels = new int[n];
            long[] prices = new long[n];
            for (int lvl = 0, i = 0; lvl < byLevel.length; lvl++) {
                if (byLevel[lvl] > 0) {
                    levels[i] = lvl;
                    prices[i++] = byLevel[lvl];
                }
            }
            out.put(e.getKey(), new PetBins(levels, prices));
        }
        return Map.copyOf(out);
    }

    /**
     * The real bare-pet BIN nearest {@code level} (within {@code maxDiff} levels, the lower price on a tie), or null
     * when the last scan had none or the Auction House has not scanned. {@code kind} is {@code <TIER>_<TYPE>}.
     */
    public static PetListing closestPetBin(String kind, int level, int maxDiff) {
        PetBins b = kind == null ? null : petBins.get(kind);
        if (b == null) return null;
        PetListing best = null;
        for (int i = 0; i < b.levels().length; i++) {
            int d = Math.abs(b.levels()[i] - level);
            if (d > maxDiff) continue;
            if (best == null || d < Math.abs(best.level() - level) || (d == Math.abs(best.level() - level) && b.prices()[i] < best.price())) {
                best = new PetListing(b.levels()[i], b.prices()[i]);
            }
        }
        return best;
    }

    /** Testkit: index {@code listings} as a scan would (pets only, no stats, history or disk); empty clears them. */
    public static void setPetListingsForTest(List<AuctionListing> listings) {
        petBins = indexPets(listings);
        com.killer560.hub.auction.MarketHooks.pricesChanged.run();
    }

    private static void addHourly(String id, long now, long price) {
        ArrayDeque<Point> d = BIN_HISTORY.computeIfAbsent(id, k -> new ArrayDeque<>());
        Point last = d.peekLast();
        if (last != null && last.atMs() / HOUR_MS == now / HOUR_MS) {
            if (price < last.price()) {
                d.pollLast();
                d.addLast(new Point(last.atMs(), price));
            }
            return;
        }
        d.addLast(new Point(now, price));
        while (d.size() > HISTORY_POINTS) {
            d.pollFirst();
        }
    }

    /** The AH is on screen (browser or reskin): keeps the ended-auctions poll alive for ten minutes. */
    public static void markInUse() {
        lastUseMs = System.currentTimeMillis();
    }

    /** Client tick: poll auctions_ended once a minute while the AH was used in the last ten minutes. */
    public static void tick() {
        long now = System.currentTimeMillis();
        if (now - lastUseMs > IN_USE_MS || now - lastPollMs < ENDED_POLL_MS || !polling.compareAndSet(false, true)) {
            return;
        }
        lastPollMs = now;
        WORKER.execute(() -> {
            try {
                ensureLoaded();
                String body = get(ENDED_URL);
                if (body != null) {
                    applyEnded(body);
                }
                saveIfDue(System.currentTimeMillis());
            } catch (Exception e) {
                LOGGER.warn("[AuctionHouse] ended-auctions poll failed: {}", e.toString());
            } finally {
                polling.set(false);
            }
        });
    }

    /**
     * The sales-history key of an accessory sold with an enrichment: the same accessory with the same extras
     * (enrichment type, recombobulated or not), so an enriched sale is never mixed with plain ones.
     */
    public static String extrasKey(String id, String enrichment, int recomb) {
        return id + "|enrich=" + enrichment.toUpperCase(java.util.Locale.ROOT) + "|recomb=" + (recomb > 0 ? 1 : 0);
    }

    private static String enrichmentOf(ItemStack stack) {
        net.minecraft.world.item.component.CustomData data = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        return data == null ? "" : data.copyTag().getStringOr("talisman_enrichment", "");
    }

    private static int recombOf(ItemStack stack) {
        net.minecraft.world.item.component.CustomData data = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        return data == null ? 0 : data.copyTag().getIntOr("rarity_upgrades", 0);
    }

    /** Adds one sale under {@code key}, keeping the newest {@link #SALES_KEPT}. Caller holds the class lock. */
    private static void record(String key, long at, long price) {
        ArrayDeque<Point> d = SALES.computeIfAbsent(key, k -> new ArrayDeque<>());
        d.addLast(new Point(at, price));
        while (d.size() > SALES_KEPT) {
            d.pollFirst();
        }
    }

    /** Test hook: records a sale as {@link #applyEnded} would. */
    public static synchronized void recordSaleForTest(String key, long at, long price) {
        record(key, at, price);
    }

    /** Parses one auctions_ended answer into the sales history; returns how many new sales were recorded. */
    public static int applyEnded(String body) {
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonArray arr = root.has("auctions") && root.get("auctions").isJsonArray() ? root.getAsJsonArray("auctions") : null;
        if (arr == null) {
            return 0;
        }
        int added = 0;
        for (JsonElement el : arr) {
            try {
                JsonObject a = el.getAsJsonObject();
                String auctionId = a.has("auction_id") ? a.get("auction_id").getAsString() : "";
                long price = a.has("price") ? a.get("price").getAsLong() : 0;
                long at = a.has("timestamp") ? a.get("timestamp").getAsLong() : System.currentTimeMillis();
                if (auctionId.isEmpty() || price <= 0 || !a.has("item_bytes")) {
                    continue;
                }
                List<ItemStack> items = LegacyItems.decodeBase64(a.get("item_bytes").getAsString());
                String id = items.isEmpty() ? "" : LegacyItems.skyblockId(items.get(0));
                if (id.isEmpty()) {
                    continue;
                }
                int count = Math.max(1, items.get(0).getCount());
                synchronized (AhMarket.class) {
                    if (!SEEN_ENDED.add(auctionId)) {
                        continue;
                    }
                    if (SEEN_ENDED.size() > 5000) {
                        SEEN_ENDED.clear();
                        SEEN_ENDED.add(auctionId);
                    }
                    record(id, at, price / count);
                    String enrichment = enrichmentOf(items.get(0));
                    if (!enrichment.isEmpty()) {
                        record(extrasKey(id, enrichment, recombOf(items.get(0))), at, price / count);
                    }
                    dirty = true;
                }
                added++;
            } catch (Exception ignored) {
                // one malformed entry never drops the rest
            }
        }
        return added;
    }

    private static String get(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                    .header("User-Agent", "Killer560sMod-AuctionHouse/1.0").GET().build();
            HttpResponse<String> response = ModNet.send(HTTP, request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() / 100 == 2 ? response.body() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static synchronized void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        if (!Files.exists(HISTORY_PATH)) {
            return;
        }
        byte[] gz;
        try {
            gz = Files.readAllBytes(HISTORY_PATH);
        } catch (IOException held) {
            LOGGER.warn("[AuctionHouse] price history could not be opened, so it is not saved over this session: {}", held.toString());
            unread = true;
            return;
        }
        try {
            String json;
            try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz))) {
                json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            readSeries(root.getAsJsonObject("bin"), BIN_HISTORY, HISTORY_POINTS);
            readSeries(root.getAsJsonObject("sales"), SALES, SALES_KEPT);
        } catch (Exception e) {
            LOGGER.warn("[AuctionHouse] price history unreadable, starting fresh: {}", e.toString());
        }
    }

    private static void readSeries(JsonObject o, Map<String, ArrayDeque<Point>> into, int max) {
        if (o == null) {
            return;
        }
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            JsonArray arr = e.getValue().getAsJsonArray();
            ArrayDeque<Point> d = new ArrayDeque<>();
            for (int i = 0; i + 1 < arr.size(); i += 2) {
                d.addLast(new Point(arr.get(i).getAsLong(), arr.get(i + 1).getAsLong()));
            }
            while (d.size() > max) {
                d.pollFirst();
            }
            if (!d.isEmpty()) {
                into.put(e.getKey(), d);
            }
        }
    }

    private static void saveIfDue(long now) {
        if (!dirty || unread || now - lastSaveMs < SAVE_EVERY_MS) {
            return;
        }
        lastSaveMs = now;
        JsonObject root = new JsonObject();
        synchronized (AhMarket.class) {
            root.add("bin", writeSeries(BIN_HISTORY));
            root.add("sales", writeSeries(SALES));
            dirty = false;
        }
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(bos)) {
                gz.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
            SharedFile.writeAtomically(HISTORY_PATH, bos.toByteArray());
        } catch (Exception e) {
            LOGGER.warn("[AuctionHouse] could not write price history: {}", e.toString());
        }
    }

    private static JsonObject writeSeries(Map<String, ArrayDeque<Point>> series) {
        JsonObject o = new JsonObject();
        for (Map.Entry<String, ArrayDeque<Point>> e : series.entrySet()) {
            JsonArray arr = new JsonArray();
            for (Point p : e.getValue()) {
                arr.add(p.atMs());
                arr.add(p.price());
            }
            o.add(e.getKey(), arr);
        }
        return o;
    }
}
