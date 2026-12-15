package com.killer560.hub.autoreclaim;

import com.killer560.hub.itemrarity.ItemRarityFeature;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.LegacyTrade;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * What Hypixel's /reclaim gives something back for: any item whose lore says it can be reclaimed, and, from the patch
 * text: a recombobulated
 * SPECIAL or VERY SPECIAL accessory (Recombobulator), an item with the old Divine Gift enchantment, an item with the old
 * Chance or Luck enchantment (books included). The patch names no item types for the enchantments, so any item matches,
 * except one whose lore sends it to /legacytrades ({@link LegacyTrade}): /reclaim does not accept those.
 * Boosters is not in the patch text: it comes from his own capture (2026-11-22, Fig armor carrying boosters was accepted
 * with the claim "Boosters") and the owner's answer
 * (2026-11-23: "every possible item you can reclaim"): ANY item with a non-empty {@code boosters} list matches, whatever its type.
 * The answer is read once per stack (weak identity cache, render thread only) and dropped on world change.
 */
public final class ReclaimRules {

    private static final Map<ItemStack, String> CACHE = new WeakHashMap<>();

    private ReclaimRules() {
    }

    /** What /reclaim returns for {@code stack} ("Recombobulator", "Divine Gift", "Chance", "Luck", "Boosters", joined by ", "), or null. */
    public static String reason(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        String r = CACHE.computeIfAbsent(stack, ReclaimRules::compute);
        return r.isEmpty() ? null : r;
    }

    public static void clear() {
        CACHE.clear();
    }

    private static String compute(ItemStack stack) {
        if (LegacyTrade.is(stack)) {
            return ""; // /reclaim refuses it: Hypixel sends it to /legacytrades
        }
        CompoundTag tag = ItemNbt.view(stack);
        if (tag == null) {
            return saysReclaim(stack) ? "Reclaimable" : "";
        }
        StringBuilder sb = new StringBuilder();
        if (tag.getIntOr("rarity_upgrades", 0) > 0) {
            String[] line = ItemRarityFeature.loreRarityLine(stack);
            if (line != null && (line[0].equals("SPECIAL") || line[0].equals("VERY SPECIAL"))
                    && line[1].contains("CESSORY")) { // ACCESSORY and HATCCESSORY
                sb.append("Recombobulator");
            }
        }
        CompoundTag ench = tag.getCompoundOrEmpty("enchantments");
        add(sb, ench, "divine_gift", "Divine Gift");
        add(sb, ench, "chance", "Chance");
        add(sb, ench, "luck", "Luck");
        if (tag.getListOrEmpty("boosters").size() > 0) {
            sb.append(sb.length() > 0 ? ", " : "").append("Boosters");
        }
        return sb.length() == 0 && saysReclaim(stack) ? "Reclaimable" : sb.toString();
    }

    /** Hypixel's own lore line "This item can be reclaimed! Use /reclaim to take back ...", on any item. */
    private static boolean saysReclaim(ItemStack stack) {
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore != null) {
            for (Component line : lore.lines()) {
                if (ChatFormatting.stripFormatting(line.getString()).contains("This item can be reclaimed")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void add(StringBuilder sb, CompoundTag ench, String id, String label) {
        if (ench.contains(id)) {
            sb.append(sb.length() > 0 ? ", " : "").append(label);
        }
    }
}
