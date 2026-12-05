package com.killer560.hub.bazaarflip;

import com.killer560.hub.auction.BazaarApi;
import com.killer560.hub.auction.BazaarOrderLevel;
import com.killer560.hub.itembrowser.SkyblockItemEntry;
import com.killer560.hub.itembrowser.SkyblockItemRepository;
import com.killer560.hub.itembrowser.SkyblockItemStackFactory;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import com.killer560.hub.util.ModLog;

/**
 * The pure-data half of the Bazaar-to-NPC Flipper: joins the live Bazaar order books against {@code npc_sell_price}
 * and costs out one buy-and-sell cycle of each product. No clicks or screens; {@link BazaarFlipFeature} acts on it.
 *
 * <p>Instant-buy prices come from {@link BazaarApi#fetchInstantBuyBooks()} ({@code buy_summary} is the book an instant
 * BUY consumes despite the name; reading it backward gives fake huge flips). The book is walked level by level because
 * the price rises as a purchase eats through it; {@link #size} stops at the NPC price, a full inventory or the purse.
 * Real margins are around 0.4%-1.5%; far above that means the book was read from the wrong side.
 */
public final class BazaarFlipScanner {

    private static final Logger LOGGER = ModLog.get("killer560smod-bazaarflip");

    /** Player inventory slots one stackable material can fill: 27 main + 9 hotbar (not reduced by what is carried). */
    public static final int INVENTORY_SLOTS = 36;

    /**
     * Fees on one cycle: the Bazaar taxes only sales to the Bazaar, never instant buys, and NPC shops take no fee, so
     * both are 0 (named so a future fee is one constant). The NPC side is limited instead: {@link BazaarFlipNpcLimit}.
     */
    public static final double INSTANT_BUY_TAX = 0.0;
    public static final double NPC_SELL_FEE = 0.0;

    /**
     * Hypixel's instant-buy QUOTE margin: the Instant Buy page quotes the book price plus 4% and refunds the extra, but
     * the purse must cover the quote before Hypixel runs the buy.
     */
    public static final double INSTANT_BUY_QUOTE_MARGIN = 0.04;

    /** A snapshot older than this (by the API's own {@code lastUpdated}) is refetched once, then refused. */
    public static final long MAX_BOOK_AGE_MS = 60_000L;

    /** Outcome of one scan. {@code error} is null on success. */
    public record ScanResult(
            long atMs,
            int productsWithNpcPrice,
            int profitableCount,
            /** Every candidate with a net profit above 0, best first by the requested ranking mode. */
            List<BazaarFlipCandidate> ranked,
            String error
    ) {
        public boolean ok() {
            return error == null;
        }
    }

    private static volatile ScanResult last = null;
    private static final AtomicBoolean scanning = new AtomicBoolean(false);

    private BazaarFlipScanner() {
    }

    /**
     * Testkit hook: when set, every scan answers with these candidates (best first) instead of fetching. Memory only,
     * and refused unless the JVM is a harness's (docs/TESTING-HOOKS.md), so a real session never gets test prices.
     */
    private static volatile List<BazaarFlipCandidate> testCandidates;

    /** True only in a harness JVM (the testkit's properties). */
    public static boolean testHooksAllowed() {
        return Boolean.getBoolean("killer560.net.offline") || Boolean.getBoolean("killer560.test.noExternalOpen");
    }

    /** Testkit only: make scans return one fixed flip, {@code units} at {@code unitCost} each, sold at {@code npc}. */
    public static void setTestCandidateForTest(String productId, String displayName, int stackSize, int units,
                                               double unitCost, double npc) {
        testCandidates = null;
        addTestCandidateForTest(productId, displayName, stackSize, units, unitCost, npc);
    }

    /** Testkit only: one more candidate, ranked after those already set. */
    public static void addTestCandidateForTest(String productId, String displayName, int stackSize, int units,
                                               double unitCost, double npc) {
        if (!testHooksAllowed()) {
            LOGGER.warn("[BazaarFlip] Ignored a test candidate outside a test harness");
            return;
        }
        double spend = units * unitCost;
        double revenue = units * npc;
        List<BazaarFlipCandidate> list = new ArrayList<>(testCandidates == null ? List.of() : testCandidates);
        list.add(new BazaarFlipCandidate(productId, displayName, stackSize, units, spend, npc, revenue,
                revenue - spend, (revenue - spend) / spend * 100.0, false));
        testCandidates = List.copyOf(list);
    }

    public static void clearTestCandidateForTest() {
        testCandidates = null;
    }

    /** Whether a test candidate is set (the testkit checks a real-looking JVM refuses one). */
    public static boolean hasTestCandidateForTest() {
        return testCandidates != null;
    }

    public static ScanResult getLast() {
        return last;
    }

    /** Drops the cached scan, so a stopped-and-restarted session never acts on a stale book. */
    public static void clear() {
        last = null;
    }

    /**
     * One fetch-and-cost pass. The HTTP request runs off the client thread; the costing runs on whatever thread the
     * future completes on. Not hooked to {@link BazaarApi#ensureAutoStarted()}'s timer: {@link BazaarFlipFeature}
     * calls it only while running.
     *
     * @param purse           coins available to spend, so the result is the best flip he can afford
     * @param mode            how to order the survivors
     * @param npcCoinsLeft    coins the NPCs will still pay today ({@link BazaarFlipNpcLimit#remaining()}): no candidate
     *                        is sized past what can be sold
     */
    public static CompletableFuture<ScanResult> scanAsync(double purse, BazaarFlipConfig.RankingMode mode,
                                                          double npcCoinsLeft) {
        List<BazaarFlipCandidate> fixed = testHooksAllowed() ? testCandidates : null;
        if (fixed != null) {
            List<BazaarFlipCandidate> list = new ArrayList<>();
            for (BazaarFlipCandidate c : fixed) {
                int units = (int) Math.min(c.units(), Math.floor(npcCoinsLeft / c.npcSellPrice()));
                if (units <= 0) {
                    continue;
                }
                double unit = c.averageUnitCost();
                double spend = units * unit * (1 + INSTANT_BUY_TAX);
                double revenue = units * c.npcSellPrice() * (1 - NPC_SELL_FEE);
                list.add(new BazaarFlipCandidate(c.productId(), c.displayName(), c.stackSize(), units, spend,
                        c.npcSellPrice(), revenue, revenue - spend, (revenue - spend) / spend * 100.0, false));
            }
            ScanResult r = new ScanResult(System.currentTimeMillis(), 1, list.size(), List.copyOf(list), null);
            last = r;
            return CompletableFuture.completedFuture(r);
        }
        if (!scanning.compareAndSet(false, true)) {
            // Never hand back an older scan as this one's answer: the caller waits for a fresh scan.
            return CompletableFuture.completedFuture(
                    new ScanResult(System.currentTimeMillis(), 0, 0, List.of(), "a scan is already running"));
        }
        return CompletableFuture.supplyAsync(() -> fetchFresh(BazaarApi::fetchInstantBuyBooks, System::currentTimeMillis))
                .handle((fresh, error) -> {
                    scanning.set(false);
                    ScanResult result;
                    if (error != null) {
                        LOGGER.warn("[BazaarFlip] Order-book fetch failed", error);
                        result = new ScanResult(System.currentTimeMillis(), 0, 0, List.of(),
                                "the Bazaar order-book fetch failed");
                    } else if (fresh.error() != null) {
                        result = new ScanResult(System.currentTimeMillis(), 0, 0, List.of(), fresh.error());
                    } else {
                        result = cost(fresh.books().books(), purse, mode, npcCoinsLeft);
                    }
                    last = result;
                    return result;
                });
    }

    /** A fetch judged fresh, or why not. */
    public record Fresh(BazaarApi.InstantBuyBooks books, int attempts, String error) {
    }

    /**
     * Fetches until the snapshot's own {@code lastUpdated} is within {@link #MAX_BOOK_AGE_MS} of now: one refetch for a
     * stale or empty answer, then a refusal naming the age. Pure apart from {@code fetch}, so the testkit drives it with
     * canned snapshots.
     */
    public static Fresh fetchFresh(java.util.function.Supplier<BazaarApi.InstantBuyBooks> fetch,
                                   java.util.function.LongSupplier now) {
        BazaarApi.InstantBuyBooks got = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            got = fetch.get();
            if (got == null || got.books().isEmpty()) {
                continue;
            }
            long age = now.getAsLong() - got.lastUpdatedMs();
            if (got.lastUpdatedMs() > 0 && age <= MAX_BOOK_AGE_MS) {
                return new Fresh(got, attempt, null);
            }
            LOGGER.warn("[BazaarFlip] Bazaar snapshot is {} s old (lastUpdated {}) - refetching", age / 1000,
                    got.lastUpdatedMs());
        }
        if (got == null || got.books().isEmpty()) {
            return new Fresh(got, 2, "the Bazaar order-book fetch failed");
        }
        return new Fresh(got, 2, String.format(java.util.Locale.US,
                "the Bazaar data Hypixel sent is %d s old (it must be under %d s) - try again in a moment",
                (now.getAsLong() - got.lastUpdatedMs()) / 1000, MAX_BOOK_AGE_MS / 1000));
    }

    /**
     * The costing itself, separate from the fetch so a known book can drive it.
     */
    public static ScanResult cost(Map<String, List<BazaarOrderLevel>> books, double purse,
                                  BazaarFlipConfig.RankingMode mode, double npcCoinsLeft) {
        if (books == null || books.isEmpty()) {
            return new ScanResult(System.currentTimeMillis(), 0, 0, List.of(),
                    "the Bazaar returned no order books");
        }
        List<SkyblockItemEntry> catalog = SkyblockItemRepository.getItems();
        if (catalog.isEmpty()) {
            return new ScanResult(System.currentTimeMillis(), 0, 0, List.of(),
                    "the Skyblock item catalog has not loaded yet - open the Item Browser once, or wait a moment");
        }
        int withNpcPrice = 0;
        int profitable = 0;
        List<BazaarFlipCandidate> survivors = new ArrayList<>();
        for (SkyblockItemEntry entry : catalog) {
            Double npc = entry.npcSellPrice();
            if (npc == null || npc <= 0) {
                continue;
            }
            List<BazaarOrderLevel> book = books.get(entry.id());
            if (book == null || book.isEmpty()) {
                continue;
            }
            withNpcPrice++;
            // Cheapest level at or above the NPC price: this book can never profit.
            if (book.getFirst().pricePerUnit() >= npc) {
                continue;
            }
            int stackSize = SkyblockItemStackFactory.materialMaxStackSize(entry.material());
            BazaarFlipCandidate candidate = size(entry.id(), entry.name(), book, npc, purse, stackSize, npcCoinsLeft);
            if (candidate == null) {
                continue;
            }
            profitable++;
            survivors.add(candidate);
        }
        survivors.sort(comparator(mode));
        return new ScanResult(System.currentTimeMillis(), withNpcPrice, profitable, List.copyOf(survivors), null);
    }

    /** Ranking. Ties broken by the other metric so the order is stable rather than input-order-dependent. */
    private static Comparator<BazaarFlipCandidate> comparator(BazaarFlipConfig.RankingMode mode) {
        if (mode == BazaarFlipConfig.RankingMode.PERCENTAGE_MARGIN) {
            return Comparator.comparingDouble(BazaarFlipCandidate::marginPercent).reversed()
                    .thenComparing(Comparator.comparingDouble(BazaarFlipCandidate::profit).reversed());
        }
        return Comparator.comparingDouble(BazaarFlipCandidate::profit).reversed()
                .thenComparing(Comparator.comparingDouble(BazaarFlipCandidate::marginPercent).reversed());
    }

    /**
     * Walks one product's instant-buy book cheapest-first and reports what a real purchase would do.
     *
     * <p>Stops at the first of three limits: the level price reaching {@code npcSellPrice} (a loss); {@link
     * #INVENTORY_SLOTS} times {@code stackSize} units (the runner checks real free space itself); or the purse, so an
     * unaffordable product sizes down and drops out when it no longer profits.
     *
     * @return the costed candidate, or null if nothing profitable can be bought at all
     */
    public static BazaarFlipCandidate size(String productId, String displayName, List<BazaarOrderLevel> book,
                                           double npcSellPrice, double purse, int stackSize) {
        return size(productId, displayName, book, npcSellPrice, purse, stackSize, Double.MAX_VALUE);
    }

    /** {@link #size(String, String, List, double, double, int)}, capped at {@code npcCoinsLeft / npcSellPrice} units
     *  (the daily NPC limit, {@link BazaarFlipNpcLimit}). */
    public static BazaarFlipCandidate size(String productId, String displayName, List<BazaarOrderLevel> book,
                                           double npcSellPrice, double purse, int stackSize, double npcCoinsLeft) {
        long sellable = npcSellPrice > 0 ? (long) Math.floor(npcCoinsLeft / npcSellPrice) : 0;
        int cap = (int) Math.min(INVENTORY_SLOTS * (long) Math.max(1, stackSize), sellable);
        if (cap <= 0) {
            return null;
        }
        long units = 0;
        double spend = 0;
        boolean capacityLimited = false;
        for (BazaarOrderLevel level : book) {
            if (level.pricePerUnit() >= npcSellPrice) {
                break;
            }
            long room = cap - units;
            if (room <= 0) {
                capacityLimited = true;
                break;
            }
            long take = Math.min(level.amount(), room);
            // Integer division on purpose (no partial unit); the purse must cover the QUOTE (book + 4%), not just the book.
            long affordable = (long) ((purse - spend * (1 + INSTANT_BUY_QUOTE_MARGIN))
                    / (level.pricePerUnit() * (1 + INSTANT_BUY_TAX) * (1 + INSTANT_BUY_QUOTE_MARGIN)));
            take = Math.min(take, affordable);
            if (take <= 0) {
                break;
            }
            units += take;
            spend += take * level.pricePerUnit() * (1 + INSTANT_BUY_TAX);
            if (units >= cap) {
                capacityLimited = true;
                break;
            }
        }
        if (units <= 0 || spend <= 0) {
            return null;
        }
        double revenue = units * npcSellPrice * (1 - NPC_SELL_FEE);
        double profit = revenue - spend;
        if (profit <= 0) {
            return null;
        }
        return new BazaarFlipCandidate(productId, displayName, stackSize, (int) units, spend, npcSellPrice,
                revenue, profit, profit / spend * 100.0, capacityLimited);
    }
}
