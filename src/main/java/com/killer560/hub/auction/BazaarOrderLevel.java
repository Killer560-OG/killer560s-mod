package com.killer560.hub.auction;

/**
 * One price level of a Hypixel Bazaar order book ({@code buy_summary}/{@code sell_summary}): {@code amount},
 * {@code pricePerUnit} and {@code orders}. Read {@link BazaarApi#fetchInstantBuyBooks()} first: the summaries are
 * named opposite to how they read.
 */
public record BazaarOrderLevel(double pricePerUnit, long amount, int orders) {
}
