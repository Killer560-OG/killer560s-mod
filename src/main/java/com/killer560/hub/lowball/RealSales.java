package com.killer560.hub.lowball;

import com.killer560.hub.pricetooltip.ItemValueCalc;
import com.killer560.hub.pricetooltip.PriceTooltipConfig;
import net.minecraft.nbt.CompoundTag;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * What an item resells for: its base price plus each upgrade at the share of its price that buyers paid for that kind in
 * real BIN sales, the base taken from recent sales like it where the relay has them. Est. Item Value counts upgrades at full price, which buyers rarely pay.
 */
public final class RealSales {

    /** Breakdown label of an upgrade, without its count, to the share buyers paid for it. A kind not listed counts in full. */
    static final Map<String, Double> SHARES = Map.ofEntries(
            Map.entry("Recombobulator", 0.7),
            Map.entry("Hot Potato Books", 0.9),
            Map.entry("Fuming Potato Books", 0.85),
            Map.entry("Enchantments", 0.55),
            Map.entry("Essence", 0.65),
            Map.entry("Star Items", 0.65),
            Map.entry("Gemstones", 0.7),
            Map.entry("Gemstone Slots", 0.7),
            Map.entry("Dye", 0.4),
            Map.entry("Skin", 0.4),
            Map.entry("Rune", 0.4));
    /** Upgrades worth less than this much of the item leave its price to the plain item's. */
    private static final double UPGRADED = 0.05;
    /** A part that already is a recent sale of the whole item, so nothing is taken off. */
    private static final String SOLD = "Enrichment (recent sale)";

    private RealSales() {
    }

    /**
     * One unit of the item, 0 with no price. With enough recent sales like an upgraded item ({@link RecentSales}), its base
     * is what those sold for above their upgrades, in place of the plain item's lowest BIN.
     */
    public static double value(CompoundTag tag, String key) {
        ItemValueCalc.Result full = full(tag, key);
        double total = 0, base = 0, upgradedFull = 0;
        for (ItemValueCalc.Part p : full.parts()) {
            if (p.label().equals(SOLD)) {
                return full.total();
            }
            total += share(p);
            if (p.label().equals("Base")) {
                base = p.value();
            } else {
                upgradedFull += p.value();
            }
        }
        if (upgradedFull >= UPGRADED * full.total() && upgradedFull > 0) {
            double sales = RecentSales.base(tag, RealSales::upgrades);
            if (sales > 0) {
                return sales + total - base;
            }
        }
        return total;
    }

    /** Changes when more sales arrive, so a value kept from {@link #value} is redone. */
    public static int generation() {
        return RecentSales.generation();
    }

    /** Done once {@link #value} has the sales it will use, at once when it has them already. */
    static CompletableFuture<?> ready(CompoundTag tag) {
        return RecentSales.ready(tag);
    }

    /** What a sold item's upgrades are worth, counted as {@link #value} counts them. */
    private static double upgrades(CompoundTag tag) {
        double total = 0;
        for (ItemValueCalc.Part p : full(tag, tag.getStringOr("id", "")).parts()) {
            if (!p.label().equals("Base")) {
                total += share(p);
            }
        }
        return total;
    }

    private static ItemValueCalc.Result full(CompoundTag tag, String key) {
        return ItemValueCalc.compute(tag, key, PriceTooltipConfig.ValueMode.FULL);
    }

    private static double share(ItemValueCalc.Part p) {
        int count = p.label().indexOf(" (");
        String kind = count < 0 ? p.label() : p.label().substring(0, count);
        return p.value() * SHARES.getOrDefault(kind.endsWith(" Essence") ? "Essence" : kind, 1.0);
    }
}
