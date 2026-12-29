package com.killer560.hub.auction;

import com.killer560.hub.util.FeedLoop;
import com.killer560.hub.util.ModNet;
import java.io.InputStreamReader;
import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.interop.DetectedMods;
import com.killer560.hub.itembrowser.SkyblockItemEntry;
import com.killer560.hub.itembrowser.SkyblockItemRepository;
import com.killer560.hub.itembrowser.SkyblockItemStackFactory;
import com.killer560.hub.profileviewer.item.LegacyItems;
import com.killer560.hub.rngmeter.HypixelMarketPrices;
import net.minecraft.ChatFormatting;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.ObjLongConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Hypixel Auction House scanner: pages {@code /skyblock/auctions} sequentially on one background thread (never
 * render/tick), {@link #PAGE_DELAY_MS} apart, every {@link #AUTO_RESCAN_MS} while something uses it ({@link #FEED}: a
 * scan is almost 60 MB and 35 s); BIN and bid auctions are kept. Icons: a live scan decodes {@code item_bytes}; a cache-only listing, and a live one while
 * {@link DetectedMods#isPackDisablerActive()} (its {@code item_model} needs Hypixel's pack), use the catalog icon.
 */
public final class AuctionHouseApi {

    private static final Logger LOGGER = ModLog.get("killer560smod-auctionhouse");

    /** The documented v2 path (keyless). */
    private static final String AUCTIONS_URL = "https://api.hypixel.net/v2/skyblock/auctions";
    private static final Path CACHE_PATH = ModPaths.config("killer560smod-auction-cache.json");
    private static final long AUTO_RESCAN_MS = 5 * 60_000L;
    /** Pause between page fetches during a scan. */
    private static final long PAGE_DELAY_MS = 250;
    /** Hard safety cap so a Hypixel response reporting a bogus totalPages can't scan forever. */
    private static final int MAX_PAGES = 400;

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-auction-scan");
        t.setDaemon(true);
        return t;
    });

    /** Known Ultimate enchant display names, longest first so "Ultimate Wise" is not cut short by a shorter prefix. */
    private static final List<String> ULTIMATE_ENCHANT_NAMES = List.of(
            "Ultimate Wise", "Ultimate Chimera", "Ultimate No Pain No Gain", "Ultimate One For All",
            "Ultimate Rend", "Ultimate Soul Eater", "Ultimate Last Stand", "Ultimate Legion",
            "Ultimate Bank", "Ultimate Combo", "Ultimate Fatal Tempo", "Ultimate Flash",
            "Ultimate Habanero Tactics", "Ultimate Inferno", "Ultimate Jerry's Workshop",
            "Ultimate Swarm", "Ultimate The One", "Ultimate Wisdom", "Ultimate Duplex",
            "Ultimate Refrigerate", "Ultimate Sharpshooter", "Ultimate Reiterate"
    );
    private static final Pattern PET_LEVEL = Pattern.compile("^\\[Lvl (\\d+)]");

    private static volatile List<AuctionListing> listings = List.of();
    private static volatile long lastScanFinishedMs = 0;
    private static volatile int lastScanTotalPages = 0;
    private static volatile int lastScanPagesDone = 0;
    private static volatile String lastScanError = null;
    private static final AtomicBoolean scanning = new AtomicBoolean(false);
    private static volatile boolean triedDiskCache = false;
    /** Page 0's {@code lastUpdated} of the last complete scan: an unchanged one means Hypixel has not refreshed its
     *  snapshot yet, so the other pages are not fetched again. */
    private static volatile long lastSnapshotUpdated = 0;
    /** When {@link #listings} was last the whole house as Hypixel sent it; 0: a part of it, an old cache, or nothing. */
    private static volatile long wholeScanMs = 0;
    /** Every listing of the last scan by uuid: an auction's item never changes, so a rescan decodes only new ones. */
    private static volatile java.util.Map<UUID, AuctionListing> byUuid = java.util.Map.of();
    /** The full scan's loop: a feature that reads the listings while it is on registers here. */
    public static final FeedLoop FEED = new FeedLoop("Auction House scan", () -> AUTO_RESCAN_MS, () -> lastScanFinishedMs,
            AuctionHouseApi::autoScan);

    static {
        FEED.whenIdle(AuctionHouseApi::release);
        HypixelMarketPrices.houseScan = AuctionHouseApi::eachRecentBin;
    }

    private AuctionHouseApi() {
    }

    /** Current cached listings for a menu that shows them (keeps the scan going, {@link FeedLoop#used}); never blocks,
     *  empty until the first scan lands on a fresh install. */
    public static List<AuctionListing> getListings() {
        FEED.used();
        return listings;
    }

    /** {@link #getListings} for a feature that keeps the scan going by its own switch on {@link #FEED}. */
    public static List<AuctionListing> peekListings() {
        return listings;
    }

    public static boolean isScanning() {
        return scanning.get();
    }

    public static long getLastScanFinishedMs() {
        return lastScanFinishedMs;
    }

    public static String getLastScanError() {
        return lastScanError;
    }

    /** 0-100, or -1 when not currently scanning / total unknown yet. */
    public static int getScanProgressPercent() {
        if (!scanning.get() || lastScanTotalPages <= 0) {
            return -1;
        }
        return Math.min(100, (int) (100L * lastScanPagesDone / lastScanTotalPages));
    }

    /** A menu that shows the listings opened: see {@link FeedLoop#used}. */
    public static void ensureAutoScanStarted() {
        FEED.used();
    }

    private static void autoScan() {
        if (!triedDiskCache) {
            triedDiskCache = true;
            WORKER.execute(AuctionHouseApi::loadFromDisk);
        }
        refreshAsync();
    }

    /** Forgets a scan nothing uses any more (tens of thousands of decoded items, and prices the flipper must not buy by):
     *  the next user starts like a new session does, from the disk cache and a full scan. */
    private static void release() {
        if (!scanning.compareAndSet(false, true)) {
            return; // a manual scan is about to replace it
        }
        try {
            listings = List.of();
            byUuid = java.util.Map.of();
            lastSnapshotUpdated = 0;
            wholeScanMs = 0;
            triedDiskCache = false;
            com.killer560.hub.auction.ah.AhMarket.clear();
        } finally {
            scanning.set(false);
        }
    }

    /** Manual refresh and the auto-scan both go through here; {@link #scanning} stops two scans at once. */
    public static CompletableFuture<Void> refreshAsync() {
        if (!scanning.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(null);
        }
        lastScanPagesDone = 0;
        lastScanTotalPages = 0;
        lastScanError = null;
        CompletableFuture<Void> done = new CompletableFuture<>();
        WORKER.execute(() -> {
            try {
                scanAllPagesBlocking();
            } catch (Exception e) {
                lastScanError = e.getMessage() != null ? e.getMessage() : e.toString();
                LOGGER.warn("[AuctionHouse] Scan failed", e);
            } finally {
                lastScanFinishedMs = System.currentTimeMillis(); // first: FEED must not see a scan that is over and still due
                scanning.set(false);
                done.complete(null);
            }
        });
        return done;
    }

    /** Runs on {@link #WORKER}: HTTP + NBT decode of every listing, page by page. Never the render/tick thread. */
    private static void scanAllPagesBlocking() throws IOException, InterruptedException {
        JsonObject first = getJson(pageUrl(0));
        // Without its page count, page 0 would be published as the whole house.
        if (first == null || !first.has("success") || !first.get("success").getAsBoolean() || !first.has("totalPages")) {
            lastScanError = "Auction House fetch failed on page 0.";
            return;
        }
        int totalPages = Math.min(MAX_PAGES, first.get("totalPages").getAsInt());
        lastScanTotalPages = Math.max(1, totalPages);
        long updated = first.has("lastUpdated") ? first.get("lastUpdated").getAsLong() : 0;
        if (updated != 0 && updated == lastSnapshotUpdated && !listings.isEmpty()) {
            lastScanPagesDone = totalPages;
            return; // Hypixel's snapshot has not changed since the last full scan: nothing to fetch.
        }
        java.util.Map<UUID, AuctionListing> previous = byUuid;
        List<AuctionListing> collected = new ArrayList<>(4096);
        collectPage(first, collected, previous);
        lastScanPagesDone = 1;
        int missed = 0;
        for (int page = 1; page < totalPages; page++) {
            Thread.sleep(PAGE_DELAY_MS);
            JsonObject json = getJson(pageUrl(page));
            if (json == null || !json.has("auctions")) {
                Thread.sleep(PAGE_DELAY_MS * 4);
                json = getJson(pageUrl(page));
            }
            if (json != null && json.has("auctions")) {
                collectPage(json, collected, previous);
            } else if (page < totalPages - 1) {
                missed++; // the last page may simply be gone: the house shrank while we paged
            }
            lastScanPagesDone = page + 1;
        }
        if (missed > 0 && !listings.isEmpty()) {
            // A partial list reads as higher lowest BINs, which the flipper and price buttons would act on.
            lastScanError = missed + " Auction House pages failed; kept the previous scan.";
            return;
        }
        publish(collected);
        lastSnapshotUpdated = missed > 0 ? 0 : updated;
        wholeScanMs = missed > 0 ? 0 : System.currentTimeMillis();
        saveToDisk(listings);
        LOGGER.info("[AuctionHouse] Scan finished: {} listings (BIN + auction) across {} pages.", collected.size(), totalPages);
    }

    /** See {@link HypixelMarketPrices#houseScan}. A scan serves until the next one has had the time to end. */
    private static boolean eachRecentBin(ObjLongConsumer<ItemStack> bin) {
        List<AuctionListing> scan = listings;
        if (scan.isEmpty() || System.currentTimeMillis() - wholeScanMs > AUTO_RESCAN_MS * 3 / 2) {
            return false;
        }
        for (AuctionListing l : scan) {
            if (l.bin()) {
                bin.accept(l.icon(), l.startingBid());
            }
        }
        return true;
    }

    /** Installs a finished scan and hands it to the market index (lowest BIN per item, hourly history). */
    private static void publish(List<AuctionListing> collected) {
        java.util.Map<UUID, AuctionListing> index = new java.util.HashMap<>(collected.size() * 2);
        for (AuctionListing l : collected) {
            index.put(l.uuid(), l);
        }
        listings = List.copyOf(collected);
        byUuid = index;
        com.killer560.hub.auction.ah.AhMarket.onScan(listings, true);
    }

    private static void collectPage(JsonObject page, List<AuctionListing> out, java.util.Map<UUID, AuctionListing> previous) {
        JsonArray auctions = page.getAsJsonArray("auctions");
        if (auctions == null) {
            return;
        }
        long now = System.currentTimeMillis();
        for (JsonElement el : auctions) {
            try {
                AuctionListing listing = decode(el.getAsJsonObject(), now, previous);
                if (listing != null) {
                    out.add(listing);
                }
            } catch (Exception e) {
                // One malformed auction entry must never abort the whole page.
            }
        }
    }

    private static AuctionListing decode(JsonObject a, long now, java.util.Map<UUID, AuctionListing> previous) {
        // Non-BIN auctions are kept too; AuctionHouseScreen's mode toggle filters which half it shows.
        boolean bin = a.has("bin") && a.get("bin").getAsBoolean();
        if (a.has("claimed") && a.get("claimed").getAsBoolean()) {
            return null;
        }
        long end = a.has("end") ? a.get("end").getAsLong() : 0;
        if (end > 0 && end < now) {
            return null;
        }
        UUID uuid = parseFlexibleUuid(getStr(a, "uuid"));
        if (uuid == null) {
            return null;
        }
        UUID auctioneer = parseFlexibleUuid(getStr(a, "auctioneer"));
        String itemName = ChatFormatting.stripFormatting(getStr(a, "item_name")).trim();
        if (itemName.isEmpty()) {
            itemName = "Unknown Item";
        }
        String tier = a.has("tier") ? a.get("tier").getAsString() : null;
        String category = a.has("category") ? a.get("category").getAsString() : null;
        long startingBid = a.has("starting_bid") ? a.get("starting_bid").getAsLong() : 0L;
        long highestBid = 0L;
        int bidCount = 0;
        if (!bin && a.has("bids") && a.get("bids").isJsonArray()) {
            bidCount = a.getAsJsonArray("bids").size();
            for (JsonElement bidEl : a.getAsJsonArray("bids")) {
                if (bidEl.isJsonObject() && bidEl.getAsJsonObject().has("amount")) {
                    long amt = bidEl.getAsJsonObject().get("amount").getAsLong();
                    if (amt > highestBid) {
                        highestBid = amt;
                    }
                }
            }
            if (a.has("highest_bid_amount") && a.get("highest_bid_amount").isJsonPrimitive()) {
                highestBid = Math.max(highestBid, a.get("highest_bid_amount").getAsLong());
            }
        }
        AuctionListing known = previous == null ? null : previous.get(uuid);
        if (known != null && known.decoded()) {
            return known.withBids(highestBid, bidCount, end); // the item was decoded on an earlier scan
        }

        ItemStack icon = ItemStack.EMPTY;
        String skyblockId = "";
        boolean decodedOk = false;
        int count = 1;
        String ultimateName = null;
        int ultimateTier = 0;
        if (a.has("item_bytes") && a.get("item_bytes").isJsonPrimitive()) {
            List<ItemStack> decoded = LegacyItems.decodeBase64(a.get("item_bytes").getAsString());
            if (!decoded.isEmpty() && !decoded.get(0).isEmpty()) {
                ItemStack stack = decoded.get(0);
                icon = stack;
                count = Math.max(1, stack.getCount());
                skyblockId = LegacyItems.skyblockId(stack);
                decodedOk = true;
                int[] tierOut = new int[1];
                ultimateName = findUltimateEnchant(DungeonChestValuer.cleanLore(stack), tierOut);
                ultimateTier = tierOut[0];
            }
        }
        if (!icon.isEmpty() && !skyblockId.isEmpty()) {
            // A paper base is Hypixel's resource-pack model with no pack loaded (give it the pre-pack look from the shared
            // table), and with a pack disabler the item's own item_model does not render: either way the catalog's icon
            // stands in, carrying the listing's own name, lore and data (stars, scrolls, pet info) that pricing reads.
            boolean paper = icon.is(Items.PAPER);
            if (paper ? !com.killer560.hub.packdisabler.ItemLooks.applyLook(icon, skyblockId) : DetectedMods.isPackDisablerActive()) {
                ItemStack catalog = iconForCachedId(skyblockId);
                if (!catalog.is(Items.PAPER)) {
                    catalog = catalog.copy();
                    copyComponent(icon, catalog, net.minecraft.core.component.DataComponents.CUSTOM_NAME);
                    copyComponent(icon, catalog, net.minecraft.core.component.DataComponents.LORE);
                    copyComponent(icon, catalog, net.minecraft.core.component.DataComponents.CUSTOM_DATA);
                    icon = catalog;
                }
            }
        }
        if (icon.isEmpty()) {
            // A failed decode never drops the listing; it shows without icon/lore info until a later scan succeeds.
            icon = new ItemStack(Items.PAPER);
        }
        if (icon.getCount() != count) {
            icon = icon.copyWithCount(count); // a catalog icon is shared and holds one: the listing's count prices it
        }
        int petLevel = parsePetLevel(itemName);
        return new AuctionListing(uuid, auctioneer, itemName, skyblockId, tier, category, startingBid, bin,
                highestBid, bidCount, end, petLevel, ultimateName, ultimateTier, decodedOk, icon);
    }

    private static <T> void copyComponent(ItemStack from, ItemStack to, net.minecraft.core.component.DataComponentType<T> type) {
        T value = from.get(type);
        if (value != null) {
            to.set(type, value);
        }
    }

    /** {@code "[Lvl 100] Golden Dragon"} -&gt; 100. -1 when the name has no pet-level prefix. */
    static int parsePetLevel(String plainItemName) {
        Matcher m = PET_LEVEL.matcher(plainItemName);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    /** Finds one of {@link #ULTIMATE_ENCHANT_NAMES} plus a roman-numeral tier in the decoded item's lore. An item holds
     *  one Ultimate enchant, so the first match is it; lore text is the source of truth, not an id table. */
    static String findUltimateEnchant(List<String> plainLoreLines, int[] tierOut) {
        for (String line : plainLoreLines) {
            String trimmed = line.trim();
            for (String name : ULTIMATE_ENCHANT_NAMES) {
                if (trimmed.startsWith(name + " ")) {
                    String romanPart = trimmed.substring(name.length()).trim();
                    Integer roman = DungeonChestValuer.roman(romanPart);
                    if (roman != null) {
                        tierOut[0] = roman;
                        return name;
                    }
                }
            }
        }
        tierOut[0] = 0;
        return null;
    }

    private static String getStr(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsString() : "";
    }

    /** uuid/auctioneer are 32-char hex without dashes; a dashed one is accepted too. */
    private static UUID parseFlexibleUuid(String s) {
        if (s == null) {
            return null;
        }
        String hex = s.replace("-", "");
        if (hex.length() != 32) {
            return null;
        }
        try {
            return new UUID(Long.parseUnsignedLong(hex.substring(0, 16), 16), Long.parseUnsignedLong(hex.substring(16), 16));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String pageUrl(int page) {
        return ModNet.url("hypixel", AUCTIONS_URL) + "?page=" + page;
    }

    private static JsonObject getJson(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(30))
                    .header("User-Agent", "Killer560sMod-AuctionHouse/1.0")
                    .GET()
                    .build();
            HttpResponse<String> response = ModNet.send(HTTP, request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() / 100 != 2 ? null : JsonParser.parseString(response.body()).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }


    /** Runs on {@link #WORKER}. Rebuilds each cached listing's icon from the item catalog by its saved {@code
     *  skyblockId}, keeping the cache file small; the first live scan replaces it with the real decoded item. */
    private static void loadFromDisk() {
        if (!Files.exists(CACHE_PATH)) {
            return;
        }
        try {
            byte[] gz = Files.readAllBytes(CACHE_PATH);
            String json;
            try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz))) {
                json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            JsonArray arr = JsonParser.parseString(json).getAsJsonArray();
            List<AuctionListing> cached = new ArrayList<>(arr.size());
            for (JsonElement el : arr) {
                JsonObject o = el.getAsJsonObject();
                UUID uuid = parseFlexibleUuid(getStr(o, "uuid"));
                if (uuid == null) {
                    continue;
                }
                UUID auctioneer = parseFlexibleUuid(getStr(o, "auctioneer"));
                String skyblockId = getStr(o, "skyblockId");
                ItemStack icon = iconForCachedId(skyblockId);
                // "bin" defaults true: a cache file from before bid auctions were kept held only BINs.
                cached.add(new AuctionListing(uuid, auctioneer, getStr(o, "itemName"), skyblockId,
                        o.has("tier") ? o.get("tier").getAsString() : null,
                        o.has("category") ? o.get("category").getAsString() : null,
                        o.has("startingBid") ? o.get("startingBid").getAsLong() : 0L,
                        o.has("bin") ? o.get("bin").getAsBoolean() : true,
                        o.has("highestBid") ? o.get("highestBid").getAsLong() : 0L,
                        o.has("bidCount") ? o.get("bidCount").getAsInt() : 0,
                        o.has("end") ? o.get("end").getAsLong() : 0L,
                        o.has("petLevel") ? o.get("petLevel").getAsInt() : -1,
                        o.has("ultimateEnchantName") ? o.get("ultimateEnchantName").getAsString() : null,
                        o.has("ultimateEnchantTier") ? o.get("ultimateEnchantTier").getAsInt() : 0,
                        false, icon));
            }
            if (!cached.isEmpty() && listings.isEmpty()) {
                listings = List.copyOf(cached);
                com.killer560.hub.auction.ah.AhMarket.onScan(listings, false); // old prices: no history point
            }
        } catch (Exception e) {
            LOGGER.warn("[AuctionHouse] Failed to read disk cache.", e);
        }
    }

    private static ItemStack iconForCachedId(String skyblockId) {
        if (skyblockId != null && !skyblockId.isEmpty()) {
            SkyblockItemEntry entry = SkyblockItemRepository.findById(skyblockId);
            if (entry != null) {
                return SkyblockItemStackFactory.build(entry);
            }
        }
        return new ItemStack(Items.PAPER);
    }

    private static void saveToDisk(List<AuctionListing> toSave) {
        try {
            Files.createDirectories(CACHE_PATH.getParent());
            JsonArray arr = new JsonArray();
            for (AuctionListing l : toSave) {
                JsonObject o = new JsonObject();
                o.addProperty("uuid", l.uuid().toString());
                if (l.auctioneer() != null) {
                    o.addProperty("auctioneer", l.auctioneer().toString());
                }
                o.addProperty("itemName", l.itemName());
                o.addProperty("skyblockId", l.skyblockId());
                if (l.tier() != null) {
                    o.addProperty("tier", l.tier());
                }
                if (l.category() != null) {
                    o.addProperty("category", l.category());
                }
                o.addProperty("startingBid", l.startingBid());
                o.addProperty("bin", l.bin());
                o.addProperty("highestBid", l.highestBid());
                o.addProperty("bidCount", l.bidCount());
                o.addProperty("end", l.end());
                o.addProperty("petLevel", l.petLevel());
                if (l.ultimateEnchantName() != null) {
                    o.addProperty("ultimateEnchantName", l.ultimateEnchantName());
                    o.addProperty("ultimateEnchantTier", l.ultimateEnchantTier());
                }
                arr.add(o);
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(bos)) {
                gz.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
            Files.write(CACHE_PATH, bos.toByteArray());
        } catch (Exception e) {
            LOGGER.warn("[AuctionHouse] Failed to write disk cache.", e);
        }
    }

    /**
     * Page 0 of {@code /v2/skyblock/auctions} decoded (the newest listings come first; the AH Flipper polls it between full
     * scans), or null when the fetch failed. Blocking: call it off the render thread. Listings the last full scan already
     * decoded reuse that decode. {@code since} is the last answer's {@code modified}: an unchanged page then comes back
     * empty with {@code lastUpdated} 0 and no body is downloaded.
     */
    public static PageZero fetchPageZero(String since) {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(pageUrl(0)))
                    .timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "Killer560sMod-AuctionHouse/1.0");
            if (since != null) {
                request.header("If-Modified-Since", since);
            }
            HttpResponse<byte[]> response = ModNet.send(HTTP, request.build(), HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 304) {
                return new PageZero(0L, List.of(), since);
            }
            if (response.statusCode() != 200) {
                return null;
            }
            JsonObject page = JsonParser.parseReader(new InputStreamReader(new ByteArrayInputStream(response.body()),
                    StandardCharsets.UTF_8)).getAsJsonObject();
            if (!page.has("success") || !page.get("success").getAsBoolean()) {
                return null;
            }
            PageZero decoded = decodePage(page);
            return new PageZero(decoded.lastUpdated(), decoded.listings(),
                    response.headers().firstValue("Last-Modified").orElse(null));
        } catch (Exception e) {
            return null;
        }
    }

    /** {@link #fetchPageZero}'s answer: Hypixel's snapshot time and the listings on the page. */
    public record PageZero(long lastUpdated, List<AuctionListing> listings, String modified) {
    }

    /** One API page body decoded the way a scan decodes it (the testkit feeds pages through here). */
    public static PageZero decodePage(JsonObject page) {
        List<AuctionListing> out = new ArrayList<>();
        collectPage(page, out, byUuid);
        long updated = page.has("lastUpdated") ? page.get("lastUpdated").getAsLong() : 0L;
        return new PageZero(updated, out, null);
    }

    /**
     * Installs listings parsed from API page bodies exactly as a scan does (same decode, same market index), without
     * the network. Returns the count. The testkit feeds trimmed real pages through here.
     */
    public static int applyPagesForTest(List<String> bodies) {
        List<AuctionListing> collected = new ArrayList<>();
        for (String body : bodies) {
            collectPage(JsonParser.parseString(body).getAsJsonObject(), collected, java.util.Map.of());
        }
        publish(collected);
        lastScanFinishedMs = System.currentTimeMillis();
        return collected.size();
    }
}
