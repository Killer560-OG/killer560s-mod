package com.killer560.hub.bazaarflip;

import com.killer560.hub.itembrowser.SkyblockItemEntry;
import com.killer560.hub.itembrowser.SkyblockItemRepository;
import com.killer560.hub.itembrowser.SkyblockItemStackFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How many of a Bazaar product fit in one inventory slot, and how many one order may hold. Hypixel stacks by its own
 * rules, not the vanilla material's. Sources, in order:
 * <ol>
 *   <li>what a live Instant Buy page showed ({@link #learn});</li>
 *   <li>enchanted books and reforge stones never stack;</li>
 *   <li>Hypixel's item catalog ({@link SkyblockItemRepository#isUnstackable});</li>
 *   <li>the material's vanilla stack size, 64 when the item is not in the catalog.</li>
 * </ol>
 * An order holds up to 71,680 items, or 256 for unstackable ones; an Instant Buy is limited by the inventory.
 */
public final class BazaarStackSizes {

    /** Units one Bazaar order may hold for an item that stacks. */
    public static final long ORDER_LIMIT = 71_680L;
    /** Units one Bazaar order may hold for an item that does not stack. */
    public static final long ORDER_LIMIT_UNSTACKABLE = 256L;

    /** Stack sizes the live pages showed this session, by product id. */
    private static final Map<String, Integer> LEARNED = new ConcurrentHashMap<>();

    private BazaarStackSizes() {
    }

    /** Units of {@code productId} one inventory slot holds. */
    public static int of(String productId) {
        if (productId == null || productId.isBlank()) {
            return 64;
        }
        Integer learned = LEARNED.get(productId);
        if (learned != null) {
            return learned;
        }
        if (productId.startsWith("ENCHANTMENT_")) {
            return 1;
        }
        SkyblockItemEntry entry = SkyblockItemRepository.findById(productId);
        if (entry == null) {
            return 64;
        }
        if ("REFORGE_STONE".equals(entry.category()) || SkyblockItemRepository.isUnstackable(productId)) {
            return 1;
        }
        return Math.max(1, SkyblockItemStackFactory.materialMaxStackSize(entry.material()));
    }

    /** The most units one Bazaar order of a product with this stack size may hold. */
    public static long orderLimit(int stackSize) {
        return stackSize <= 1 ? ORDER_LIMIT_UNSTACKABLE : ORDER_LIMIT;
    }

    /** The most units one Bazaar order of {@code productId} may hold. */
    public static long orderLimitOf(String productId) {
        return orderLimit(of(productId));
    }

    /**
     * A live Instant Buy page said "Fill my inventory!" buys {@code fillAmount} while the inventory had {@code emptySlots}
     * free slots. When the fill is no more than one per free slot, the product does not stack: remembered for the session.
     * Returns the stack size now believed.
     */
    public static int learn(String productId, long fillAmount, int emptySlots) {
        if (productId == null || productId.isBlank() || fillAmount < 1 || emptySlots < 1) {
            return of(productId);
        }
        int believed = of(productId);
        if (believed > 1 && fillAmount <= emptySlots) {
            LEARNED.put(productId, 1);
            return 1;
        }
        return believed;
    }

    /** Testkit: forget what live pages taught. */
    public static void clearLearnedForTest() {
        LEARNED.clear();
    }
}
