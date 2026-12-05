package com.killer560.hub.auction;

import net.minecraft.world.item.ItemStack;

import java.util.UUID;

/** One Hypixel AH listing (BIN or bid; shape in {@link AuctionHouseApi}); the screen filters by {@link
 *  com.killer560.hub.auction.AuctionConfig.ListingMode}. {@code icon} is the decoded item, or for a cache-only listing
 *  a catalog icon by {@link #skyblockId}, never a placeholder. */
public record AuctionListing(
        UUID uuid,
        UUID auctioneer,
        /** Display name as shown in-game (pet "[Lvl N]" prefix, reforge, stars), color codes stripped. */
        String itemName,
        /** {@code ExtraAttributes.id} of the item, or "" if item_bytes could not be decoded (the listing still shows). */
        String skyblockId,
        /** Rarity tier string (e.g. {@code LEGENDARY}), or null. */
        String tier,
        String category,
        long startingBid,
        /** True for a BIN (buy-it-now) listing, false for a normal bid auction. */
        boolean bin,
        /** Highest bid so far on a non-BIN auction (max of {@code bids[].amount}), 0 for a BIN or no bids; see {@link AuctionHouseApi#decode}. */
        long highestBid,
        /** Number of bids placed ({@code bids} array length); 0 for a BIN. */
        int bidCount,
        /** Auction end time, epoch millis. */
        long end,
        /** Pet level from the {@code [Lvl N]} name prefix, or -1; see {@link AuctionHouseApi#parsePetLevel}. */
        int petLevel,
        /** Ultimate enchant name (e.g. "Ultimate Wise") from the decoded lore, or null; see {@link AuctionHouseApi#findUltimateEnchant}. */
        String ultimateEnchantName,
        /** Roman-numeral tier of {@link #ultimateEnchantName}, 0 if none. */
        int ultimateEnchantTier,
        /** True when {@link #icon} is the item decoded from the listing's own {@code item_bytes}; false for a
         *  disk-cache-only listing or a failed decode. */
        boolean decoded,
        ItemStack icon
) {
    public boolean isPet() {
        return petLevel >= 0;
    }

    public boolean hasUltimateEnchant() {
        return ultimateEnchantName != null;
    }

    /** What the listing costs to act on now: the highest bid on a bid auction that has one, else the starting bid (the
     *  BIN price for a BIN). Used for the Price sort/display in both modes. */
    public long currentPrice() {
        return highestBid > 0 ? highestBid : startingBid;
    }

    /** The same listing with new bid numbers (a rescan of an auction whose item was already decoded). */
    public AuctionListing withBids(long newHighestBid, int newBidCount, long newEnd) {
        return new AuctionListing(uuid, auctioneer, itemName, skyblockId, tier, category, startingBid, bin,
                newHighestBid, newBidCount, newEnd, petLevel, ultimateEnchantName, ultimateEnchantTier, decoded, icon);
    }
}
