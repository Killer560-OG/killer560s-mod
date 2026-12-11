package com.killer560.hub.mining.profit;

import com.killer560.hub.auction.BazaarApi;
import com.killer560.hub.auction.BazaarProduct;
import com.killer560.hub.rngmeter.RngItem;
import com.killer560.hub.rngmeter.RngSource;

import java.util.Locale;

/**
 * Shared coin-value lookup for both mining profit trackers. Makes no HTTP call of its own; tries
 * {@link BazaarApi#getProducts()} (live instant-sell price, already running for the Bazaar tab) first, then
 * {@link RngMeterEngine#PRICES} (AH lowest BIN + Bazaar cache) for what Bazaar doesn't list. An item neither prices
 * returns {@code null}: callers show it as "unpriced", never as zero.
 */
public final class MiningItemPricer {

    private MiningItemPricer() {
    }

    /**
     * @param skyblockId the item's {@code ExtraAttributes.id} (see {@code autoroutes.ItemIdentity#of}), or a
     *                    best-effort id built from its display name. May be null.
     * @return coins for ONE unit, or null if unpriced anywhere.
     */
    public static Double priceOf(String skyblockId) {
        if (skyblockId == null || skyblockId.isBlank()) {
            return null;
        }
        String id = skyblockId.trim().toUpperCase(Locale.ROOT);

        // 1) Bazaar.
        for (BazaarProduct product : BazaarApi.getProducts()) {
            if (product.productId().equalsIgnoreCase(id)) {
                return product.sellPrice() > 0 ? product.sellPrice() : null;
            }
        }

        // 2) AH lowest-BIN / Bazaar fallback.
        RngSource source = id.startsWith("PET_") || id.startsWith("RUNE_") ? RngSource.AH : RngSource.BAZAAR;
        Long price = com.killer560.hub.rngmeter.HypixelMarketPrices.SHARED.getPrice(new RngItem("Mining", id, id, source, 0L, false));
        return price == null ? null : price.doubleValue();
    }

    /** Ensures the Bazaar scan this class depends on is running; safe every tick, a no-op after the first call. */
    public static void ensurePricesLoading() {
        BazaarApi.ensureAutoStarted();
        com.killer560.hub.rngmeter.HypixelMarketPrices.SHARED.refreshIfStale();
    }

    public static String shortNumber(double value) {
        double abs = Math.abs(value);
        if (abs >= 1_000_000_000d) return String.format(Locale.US, "%.2fB", value / 1_000_000_000d);
        if (abs >= 1_000_000d) return String.format(Locale.US, "%.2fM", value / 1_000_000d);
        if (abs >= 1_000d) return String.format(Locale.US, "%.1fk", value / 1_000d);
        return String.format(Locale.US, "%.0f", value);
    }
}
