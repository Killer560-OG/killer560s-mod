package com.killer560.hub.ahflip;

import com.killer560.hub.auction.AuctionHouseApi;
import com.killer560.hub.auction.AuctionListing;
import com.killer560.hub.util.ModLog;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The lowest BINs per {@link AhItemKey}, built from the Auction House's last full scan ({@code AuctionHouseApi}, every five
 * minutes while something uses it). Rebuilt off the render thread whenever a new scan lands; until then the last index
 * answers. Only listings whose item was decoded count (a disk-cache listing has a catalog icon, not the item).
 */
public final class AhMarketIndex {

    private static final Logger LOGGER = ModLog.get("killer560smod-ahflip");
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-ahflip-index");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicBoolean building = new AtomicBoolean(false);

    private static volatile Map<String, AhFlipPricing.Market> markets = Map.of();
    private static volatile List<AuctionListing> builtFrom;
    private static long builtAtMs;

    private AhMarketIndex() {
    }

    /** Starts a rebuild when the scan changed since the last one. Cheap; call it every tick. */
    public static void refreshIfStale() {
        List<AuctionListing> now = AuctionHouseApi.peekListings();
        if (now == builtFrom || now.isEmpty() || !com.killer560.hub.util.JoinDefer.settled() || !building.compareAndSet(false, true)) {
            return;
        }
        WORKER.execute(() -> {
            try {
                rebuild(now);
            } catch (Exception e) {
                LOGGER.warn("[AhFlip] Couldn't index the AH scan", e);
            } finally {
                building.set(false);
            }
        });
    }

    /** The scan this was built from was dropped as too old: nothing has a price until the next one. */
    static void clear() {
        markets = Map.of();
        builtFrom = null;
    }

    /** Indexes {@code listings} now, on the calling thread (the testkit's way in). */
    public static void rebuild(List<AuctionListing> listings) {
        List<AhFlipPricing.Row> rows = new ArrayList<>(listings.size());
        for (AuctionListing l : listings) {
            if (!l.bin() || !l.decoded()) {
                continue;
            }
            String key = AhItemKey.of(l.icon(), l.itemName());
            if (!key.isEmpty()) {
                rows.add(new AhFlipPricing.Row(key, l.uuid(), l.startingBid() / Math.max(1, l.icon().getCount())));
            }
        }
        markets = AhFlipPricing.index(rows);
        long now = System.currentTimeMillis();
        List<AuctionListing> before = builtFrom;
        if (before != null && now - builtAtMs >= 60_000L) {
            com.killer560.hub.fliphub.FlipSpeed.ahScan(gone(before, listings, now), (now - builtAtMs) / 3_600_000.0);
        }
        builtAtMs = now;
        builtFrom = listings;
        LOGGER.info("[AhFlip] Indexed {} BINs into {} items", rows.size(), markets.size());
    }

    /** Per item key, the BINs of {@code before} that are not in {@code now} and had not run out: sold or taken down.
     *  Empty when over half left at once (a cut-short scan, not sales). */
    static Map<String, int[]> gone(List<AuctionListing> before, List<AuctionListing> now, long nowMs) {
        java.util.Set<java.util.UUID> live = new java.util.HashSet<>(now.size() * 2);
        for (AuctionListing l : now) {
            live.add(l.uuid());
        }
        Map<String, int[]> gone = new java.util.HashMap<>();
        int left = 0;
        int bins = 0;
        for (AuctionListing l : before) {
            if (!l.bin() || !l.decoded() || l.end() <= nowMs) {
                continue;
            }
            bins++;
            if (!live.contains(l.uuid())) {
                String key = AhItemKey.of(l.icon(), l.itemName());
                if (!key.isEmpty()) {
                    gone.computeIfAbsent(key, k -> new int[1])[0]++;
                    left++;
                }
            }
        }
        return left * 2 > bins ? Map.of() : gone;
    }

    /** The market of {@code key}, or null when the scan has no BIN of it. */
    public static AhFlipPricing.Market market(String key) {
        return key == null ? null : markets.get(key);
    }

    /** The lowest BIN of one {@code key}, or -1. A plain id the index has not built yet falls back to the scan's own lowest. */
    public static long lowestBin(String key) {
        AhFlipPricing.Market m = market(key);
        if (m != null && m.lowest() > 0) {
            return m.lowest();
        }
        if (key != null && !key.isEmpty() && !AhItemKey.isPet(key) && key.indexOf('*') < 0 && key.indexOf('+') < 0) {
            return com.killer560.hub.auction.ah.AhMarket.liveLowestBin(key);
        }
        return -1;
    }

    /** How many items the index holds (the testkit asserts it was built). */
    public static int size() {
        return markets.size();
    }
}
