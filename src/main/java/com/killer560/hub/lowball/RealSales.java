package com.killer560.hub.lowball;

import com.killer560.hub.pricetooltip.ItemValueCalc;
import com.killer560.hub.pricetooltip.PriceTooltipConfig;
import net.minecraft.nbt.CompoundTag;

import java.util.Map;

/**
 * What an item resells for: its base price plus each upgrade at the share of its price that buyers paid for that kind in
 * real BIN sales. Est. Item Value counts upgrades at full price, which buyers rarely pay.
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
    /** A part that already is a recent sale of the whole item, so nothing is taken off. */
    private static final String SOLD = "Enrichment (recent sale)";

    private RealSales() {
    }

    /** One unit of the item, 0 with no price. */
    public static double value(CompoundTag tag, String key) {
        ItemValueCalc.Result full = ItemValueCalc.compute(tag, key, PriceTooltipConfig.ValueMode.FULL);
        double total = 0;
        for (ItemValueCalc.Part p : full.parts()) {
            if (p.label().equals(SOLD)) {
                return full.total();
            }
            int count = p.label().indexOf(" (");
            String kind = count < 0 ? p.label() : p.label().substring(0, count);
            total += p.value() * SHARES.getOrDefault(kind.endsWith(" Essence") ? "Essence" : kind, 1.0);
        }
        return total;
    }
}
