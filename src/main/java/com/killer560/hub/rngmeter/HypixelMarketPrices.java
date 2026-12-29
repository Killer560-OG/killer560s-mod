package com.killer560.hub.rngmeter;

import com.killer560.hub.itembrowser.SkyblockItemEntry;
import com.killer560.hub.itembrowser.SkyblockItemRepository;
import com.killer560.hub.util.FeedLoop;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModNet;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.ObjLongConsumer;
import java.util.function.Predicate;

/**
 * Live Bazaar and Auction House lowest-BIN prices: the Bazaar in one GET, the AH by paging the auctions endpoint and
 * decoding each BIN listing's gzip NBT {@code item_bytes} with {@link NbtIo} to read its item ID. That is almost 60 MB a
 * time, so it repeats only while something uses it ({@link #FEED}), and a scan the Auction House just made is read
 * instead ({@link #houseScan}).
 */
public final class HypixelMarketPrices {

    private static final Logger LOGGER = ModLog.get("killer560smod-rngmeter-prices");
    private static final String BAZAAR_URL = ModNet.url("hypixel", "https://api.hypixel.net/v2/skyblock/bazaar");
    private static final String AUCTIONS_URL = ModNet.url("hypixel", "https://api.hypixel.net/skyblock/auctions");
    private static final int PAGE_BATCH_SIZE = 10;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private final Map<String, Long> bazaarSellPrice = new ConcurrentHashMap<>();
    /** Both quick_status sides, for callers with their own price mode: {@code sellPrice} (instant sell), {@code buyPrice} (sell offer). */
    private final Map<String, Long> bazaarInstaSell = new ConcurrentHashMap<>();
    private final Map<String, Long> bazaarSellOffer = new ConcurrentHashMap<>();
    private final Map<String, Long> ahLowestBin = new ConcurrentHashMap<>();

    /** The scan in flight, swapped over {@link #ahLowestBin} when it finishes so reads never see a half-filled map. */
    private volatile Map<String, Long> ahScanInFlight = new ConcurrentHashMap<>();

    private final java.util.concurrent.atomic.AtomicInteger ahPagesFailed = new java.util.concurrent.atomic.AtomicInteger();

    /** Own pool for a scan's blocking HTTP and NBT work, so the common pool is not starved. */
    private static final java.util.concurrent.ExecutorService IO = newIoPool();

    private static java.util.concurrent.ExecutorService newIoPool() {
        java.util.concurrent.atomic.AtomicInteger n = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.ThreadPoolExecutor pool = new java.util.concurrent.ThreadPoolExecutor(
                PAGE_BATCH_SIZE, PAGE_BATCH_SIZE, 30, TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(), r -> {
                    Thread t = new Thread(r, "killer560smod-rngmeter-io-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                });
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    /** The one price feed every feature reads. */
    public static final HypixelMarketPrices SHARED = new HypixelMarketPrices();
    /** Its loop: a feature that prices by {@link #SHARED} while it is on registers here, a menu marks its use. */
    public static final FeedLoop FEED = new FeedLoop("Market prices",
            () -> RngMeterConfig.getInstance().getRefreshIntervalMinutes() * 60_000L, () -> SHARED.lastRefreshedAtMs,
            () -> SHARED.refresh(true));

    /**
     * Hands every BIN (the decoded item, the whole stack's price) of a complete and recent scan of the house to its
     * argument, or returns false when there is none. {@code auction/AuctionHouseApi} sets it: this library cannot name it.
     */
    public static volatile Predicate<ObjLongConsumer<ItemStack>> houseScan = bin -> false;

    private volatile boolean refreshing = false;
    private volatile long lastRefreshedAtMs = 0;
    private volatile String lastError = null;

    public boolean isRefreshing() { return refreshing; }

    /** The Bazaar lands first; until the first scan ends, auction-only items have no price yet. */
    public boolean isFirstScanRunning() { return refreshing && lastRefreshedAtMs == 0; }

    public long getLastRefreshedAtMs() { return lastRefreshedAtMs; }

    public String getLastError() { return lastError; }

    public int getBazaarPriceCount() { return bazaarSellPrice.size(); }

    public int getAhPriceCount() { return ahLowestBin.size(); }

    public boolean hasBazaarProduct(String id) { return bazaarSellPrice.containsKey(id); }

    /** Bazaar instant-sell or sell-offer price, else the AH lowest BIN; null when neither knows the item. */
    public Long getPrice(String id, boolean sellOffer) {
        if (id == null || id.isEmpty()) return null;
        Long bazaar = (sellOffer ? bazaarSellOffer : bazaarInstaSell).get(id);
        if (bazaar == null) {
            bazaar = bazaarSellPrice.get(id); // a feed from before both sides were kept
        }
        return bazaar != null ? bazaar : ahLowestBin.get(id);
    }

    /** Testkit only. */
    public void putBazaarPriceForTest(String id, long instaSell, long sellOffer) {
        bazaarInstaSell.put(id, instaSell);
        bazaarSellOffer.put(id, sellOffer);
        bazaarSellPrice.put(id, instaSell);
    }

    /** Testkit only. */
    public void removeBazaarPriceForTest(String id) {
        bazaarInstaSell.remove(id);
        bazaarSellOffer.remove(id);
        bazaarSellPrice.remove(id);
    }

    public Long getPrice(RngItem item) {
        if (item.source() == RngSource.AH) return ahLowestBin.get(item.id());
        syncBazaarMode();
        Long bazaarPrice = bazaarSellPrice.get(item.id());
        return bazaarPrice != null ? bazaarPrice : ahLowestBin.get(item.id());
    }

    /** The Bazaar mode {@link #bazaarSellPrice} was filled for: -1 not read yet, else 0/1. */
    private volatile int appliedBuyMode = -1;

    /** Refills bazaarSellPrice from the two kept sides when the Bazaar Pricing setting flipped since the last fetch. */
    private void syncBazaarMode() {
        boolean wanted = RngMeterConfig.getInstance().isUseInstantBuyPrice();
        int applied = appliedBuyMode;
        if (applied == (wanted ? 1 : 0)) return;
        appliedBuyMode = wanted ? 1 : 0;
        if (applied < 0) {
            return;
        }
        for (Map.Entry<String, Long> e : (wanted ? bazaarSellOffer : bazaarInstaSell).entrySet()) {
            bazaarSellPrice.put(e.getKey(), e.getValue());
        }
    }

    private static final long STALE_AFTER_MS = 10 * 60 * 1000L;

    /** Refreshes only if never fetched yet or the last fetch is older than 10 minutes. */
    public void refreshIfStale() {
        if (!refreshing && (lastRefreshedAtMs == 0 || System.currentTimeMillis() - lastRefreshedAtMs > STALE_AFTER_MS)) {
            refresh(true);
        }
    }

    /** Background refresh of both price maps from Hypixel itself; no-op while one runs. */
    public void refreshAsync() {
        refresh(false);
    }

    /** {@code shareScan}: a scan that is a few minutes old will do for the auction prices. */
    private void refresh(boolean shareScan) {
        synchronized (this) {
            if (refreshing) return;
            refreshing = true;
        }
        lastError = null;
        ahPagesFailed.set(0);
        long startedAt = System.currentTimeMillis();
        CompletableFuture.runAsync(this::fetchBazaarPrices, IO)
                .thenCompose(v -> fetchAhLowestBins(shareScan))
                .whenComplete((v, err) -> {
                    if (err != null) {
                        lastError = err.getMessage() != null ? err.getMessage() : err.toString();
                    }
                    // Swap in only a non-empty scan; one with a missing page is laid over the old prices instead.
                    if (!ahScanInFlight.isEmpty()) {
                        if (ahPagesFailed.get() == 0) {
                            ahLowestBin.clear();
                        }
                        ahLowestBin.putAll(ahScanInFlight);
                    }
                    lastRefreshedAtMs = System.currentTimeMillis();
                    refreshing = false;
                    LOGGER.info("Price refresh finished in {}ms: {} bazaar prices, {} AH prices, error={}",
                            lastRefreshedAtMs - startedAt, bazaarSellPrice.size(), ahLowestBin.size(), lastError);
                });
    }

    private void fetchBazaarPrices() {
        try {
            JsonObject resp = getJson(BAZAAR_URL);
            if (resp == null || !resp.has("success") || !resp.get("success").getAsBoolean()) {
                lastError = "Bazaar fetch failed: no usable response";
                return;
            }
            boolean useBuyPrice = RngMeterConfig.getInstance().isUseInstantBuyPrice();
            String priceField = useBuyPrice ? "buyPrice" : "sellPrice";
            JsonObject products = resp.getAsJsonObject("products");
            for (Map.Entry<String, JsonElement> entry : products.entrySet()) {
                JsonObject quickStatus = entry.getValue().getAsJsonObject().getAsJsonObject("quick_status");
                if (quickStatus != null && quickStatus.has(priceField)) {
                    bazaarSellPrice.put(entry.getKey(), quickStatus.get(priceField).getAsLong());
                }
                if (quickStatus != null && quickStatus.has("sellPrice") && quickStatus.has("buyPrice")) {
                    bazaarInstaSell.put(entry.getKey(), Math.round(quickStatus.get("sellPrice").getAsDouble()));
                    bazaarSellOffer.put(entry.getKey(), Math.round(quickStatus.get("buyPrice").getAsDouble()));
                }
            }
            appliedBuyMode = useBuyPrice ? 1 : 0;
        } catch (Exception e) {
            lastError = "Bazaar fetch failed: " + e.getMessage();
        }
    }

    private CompletableFuture<Void> fetchAhLowestBins(boolean shareScan) {
        // Every item id, so Bazaar-sourced items have an AH fallback.
        Set<String> wantedIds = new HashSet<>();
        for (List<RngItem> category : RngItemData.ALL_CATEGORIES) {
            for (RngItem item : category) {
                wantedIds.add(item.id());
            }
        }
        wantedIds.addAll(RngItemNames.BY_NAME.values());
        // The Item Browser and price tooltip show the full catalog.
        for (SkyblockItemEntry entry : SkyblockItemRepository.getItems()) {
            wantedIds.add(entry.id());
        }

        ahScanInFlight = new ConcurrentHashMap<>();
        if (shareScan && houseScan.test((stack, bid) -> offer(ahItem(ItemNbt.view(stack), stack.getCount()), bid, wantedIds))) {
            LOGGER.info("AH prices read from the Auction House's own scan");
            return CompletableFuture.completedFuture(null);
        }

        return CompletableFuture.supplyAsync(() -> getJson(auctionsUrl(0)), IO)
                .thenCompose(first -> {
                    if (first == null || !first.has("success") || !first.get("success").getAsBoolean()) {
                        lastError = "AH fetch failed: unexpected response on page 0";
                        return CompletableFuture.completedFuture(null);
                    }
                    processAuctionPage(first, wantedIds);
                    int totalPages = first.has("totalPages") ? first.get("totalPages").getAsInt() : 1;

                    CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
                    for (int start = 1; start < totalPages; start += PAGE_BATCH_SIZE) {
                        int batchStart = start;
                        int batchEnd = Math.min(start + PAGE_BATCH_SIZE, totalPages);
                        chain = chain.thenCompose(v -> {
                            CompletableFuture<?>[] pageFutures = new CompletableFuture[batchEnd - batchStart];
                            for (int p = batchStart; p < batchEnd; p++) {
                                int page = p;
                                pageFutures[p - batchStart] = CompletableFuture
                                        .supplyAsync(() -> getJson(auctionsUrl(page)), IO)
                                        .thenAccept(pageJson -> {
                                            if (pageJson != null) {
                                                processAuctionPage(pageJson, wantedIds);
                                            } else {
                                                ahPagesFailed.incrementAndGet();
                                            }
                                        });
                            }
                            return CompletableFuture.allOf(pageFutures);
                        });
                    }
                    return chain;
                });
    }

    private void processAuctionPage(JsonObject page, Set<String> wantedIds) {
        JsonArray auctions = page.getAsJsonArray("auctions");
        if (auctions == null) return;
        for (JsonElement el : auctions) {
            JsonObject auction = el.getAsJsonObject();
            if (!auction.has("bin") || !auction.get("bin").getAsBoolean()) continue;
            String itemBytes = auction.has("item_bytes") ? auction.get("item_bytes").getAsString() : null;
            if (itemBytes == null) continue;
            offer(extractItem(itemBytes), auction.get("starting_bid").getAsLong(), wantedIds);
        }
    }

    /** One BIN of the scan in flight; {@code item} null when it could not be read. */
    private void offer(AhItem item, long startingBid, Set<String> wantedIds) {
        if (item == null) return;
        String id = item.id();
        // Rune and pet ids are synthesized from menu names, so they cannot be listed ahead; always kept (small).
        boolean alwaysWanted = id.startsWith("RUNE_") || id.startsWith("PET_");
        if (!alwaysWanted && !wantedIds.contains(id)) return;
        long price = startingBid / item.count(); // a stack listing: one item's price
        ahScanInFlight.merge(id, price, Math::min);
        if (item.petTierId() != null) {
            ahScanInFlight.merge(item.petTierId(), price, Math::min);
        }
    }

    /** One listing's item: its price id, for a pet also {@code PET_<TYPE>_<TIER>}, and the stack count. */
    private record AhItem(String id, String petTierId, int count) {
    }

    /**
     * Decodes a base64 gzip NBT item_bytes blob into the item ID. {@link NbtIo#readCompressed} gunzips itself, so it
     * must get the compressed bytes.
     */
    private static AhItem extractItem(String base64ItemBytes) {
        try {
            byte[] compressed = Base64.getDecoder().decode(base64ItemBytes);
            CompoundTag root = NbtIo.readCompressed(new ByteArrayInputStream(compressed), NbtAccounter.unlimitedHeap());
            ListTag items = root.getListOrEmpty("i");
            if (items.size() == 0) return null;
            CompoundTag item = items.getCompoundOrEmpty(0);
            return ahItem(item.getCompoundOrEmpty("tag").getCompoundOrEmpty("ExtraAttributes"),
                    Math.max(1, item.getByteOr("Count", (byte) 1)));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * The price ids of an item by its SkyBlock data ({@code null}: none). Pets (id "PET") become {@code PET_<TYPE>} (any
     * rarity) plus {@code PET_<TYPE>_<TIER>} from petInfo, runes (id "RUNE") become {@code RUNE_<TYPE>_<LEVEL>}.
     */
    private static AhItem ahItem(CompoundTag extraAttributes, int count) {
        if (extraAttributes == null) return null;
        try {
            String id = extraAttributes.getStringOr("id", null);
            if ("PET".equals(id)) {
                String petInfo = extraAttributes.getStringOr("petInfo", null);
                if (petInfo == null) return null;
                JsonObject info = JsonParser.parseString(petInfo).getAsJsonObject();
                String type = "PET_" + info.get("type").getAsString();
                return new AhItem(type, info.has("tier") ? type + "_" + info.get("tier").getAsString() : null, count);
            }
            if ("RUNE".equals(id)) {
                CompoundTag runes = extraAttributes.getCompoundOrEmpty("runes");
                if (runes.isEmpty()) return null;
                String runeType = runes.keySet().iterator().next();
                int level = runes.getIntOr(runeType, 1);
                return new AhItem("RUNE_" + runeType + "_" + level, null, count);
            }
            return id == null ? null : new AhItem(id, null, count);
        } catch (Exception e) {
            return null;
        }
    }

    private static String auctionsUrl(int page) {
        // Keyless endpoint: never append an API key.
        return AUCTIONS_URL + "?page=" + page;
    }

    private JsonObject getJson(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(java.time.Duration.ofSeconds(30))
                    .header("User-Agent", "Killer560sMod-RNGMeter/1.0")
                    .GET()
                    .build();
            HttpResponse<String> response = ModNet.send(http, request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) return null;
            return JsonParser.parseString(response.body()).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }
}
