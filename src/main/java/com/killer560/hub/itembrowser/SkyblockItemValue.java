package com.killer560.hub.itembrowser;

import com.killer560.hub.rngmeter.RngItem;
import com.killer560.hub.rngmeter.RngSource;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;

/**
 * Shared "what is this item worth" lookup, one value source for the Item Value tooltip and the browser's value sort:
 * <ul>
 *   <li>{@link #getValue(String)} - a catalog id straight to {@link RngMeterEngine#PRICES}, the existing Bazaar-first /
 *   AH-lowest-BIN price engine ({@link com.killer560.hub.rngmeter.HypixelMarketPrices}), reused as
 *   {@link com.killer560.hub.croesus.DungeonChestValuer} does.</li>
 *   <li>{@link #getValue(ItemStack)} - resolves any {@code ItemStack} to its Hypixel id first (ported from
 *   {@code DungeonChestValuer#priceStack}: enchanted books and pets build their id from NBT sub-fields), then the same lookup.</li>
 * </ul>
 * Both return null (never 0 or a guess) when nothing is known, which call sites must handle instead of showing "0 coins".
 */
public final class SkyblockItemValue {

    private SkyblockItemValue() {
    }

    /** Live unit price for a catalog id, or null if nothing is known (prices not loaded, or not tradable). */
    public static Long getValue(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        com.killer560.hub.rngmeter.HypixelMarketPrices.FEED.used();
        return com.killer560.hub.rngmeter.HypixelMarketPrices.SHARED.getPrice(new RngItem("", "", id, RngSource.BAZAAR, 0, false));
    }

    /** Changes whenever the shared price engine finishes a refresh; the browser re-sorts a value sort on it. */
    public static long priceStamp() {
        return com.killer560.hub.rngmeter.HypixelMarketPrices.SHARED.getLastRefreshedAtMs();
    }

    /** Live unit price for an item stack, or null if it couldn't be identified or has no known price. */
    public static Long getValue(ItemStack stack) {
        String id = extractId(stack);
        return id == null ? null : getValue(id);
    }

    /** Hypixel internal item id for a stack, ported from {@code DungeonChestValuer#priceStack} (enchanted books resolve to
     *  {@code ENCHANTMENT_<NAME>_<LEVEL>}, pets to {@code PET_<TYPE>}, a {@code STARRED_} prefix is stripped); null for
     *  anything with no Hypixel item NBT. */
    public static String extractId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        // Read only, no deep copy: the item value tooltip asks this for the hovered stack every frame.
        CompoundTag tag = com.killer560.hub.util.ItemNbt.view(stack);
        if (tag == null) {
            return null;
        }
        String id = tag.getStringOr("id", null);
        if (id == null || id.isEmpty()) {
            return null;
        }
        if (id.equals("ENCHANTED_BOOK")) {
            CompoundTag ench = tag.getCompoundOrEmpty("enchantments");
            if (ench.keySet().size() != 1) {
                return null; // a book with 0 or 2+ enchants isn't one specific tradable id
            }
            String key = ench.keySet().iterator().next();
            int level = ench.getIntOr(key, 1);
            return "ENCHANTMENT_" + key.toUpperCase(Locale.US) + "_" + level;
        }
        if (id.equals("PET")) {
            try {
                String type = com.google.gson.JsonParser.parseString(tag.getStringOr("petInfo", "{}"))
                        .getAsJsonObject().get("type").getAsString();
                return "PET_" + type;
            } catch (Exception e) {
                return null;
            }
        }
        return com.killer560.hub.util.ItemNbt.baseId(id);
    }

    /** "1.25M", "350k": the shorthand {@code DungeonChestValuer.formatCoins} uses, kept as its own copy because croesus
     *  already depends on itembrowser, not the other way around. */
    public static String formatCoins(long coins) {
        long abs = Math.abs(coins);
        String sign = coins < 0 ? "-" : "";
        if (abs >= 1_000_000_000L) {
            return sign + String.format(Locale.US, "%.2fB", abs / 1e9);
        }
        if (abs >= 1_000_000L) {
            return sign + String.format(Locale.US, "%.2fM", abs / 1e6);
        }
        return abs >= 1_000L ? sign + String.format(Locale.US, "%.1fk", abs / 1e3) : sign + abs;
    }
}
