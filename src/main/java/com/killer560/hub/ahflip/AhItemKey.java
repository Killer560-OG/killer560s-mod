package com.killer560.hub.ahflip;

import com.killer560.hub.util.ItemNbt;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Which listings count as "the same item" for the AH Flipper's sale price and the AH Price Buttons' Copy LBIN.
 *
 * <p>The SkyBlock id alone lumps a 0-star item with a 5-star one, and every pet is id {@code PET}. The key adds what moves
 * the price most and is cheap to read off the item's custom data (Hypixel's ExtraAttributes, the same keys
 * {@code ListingHelperFeature} reads): dungeon stars ({@code upgrade_level}, or the older {@code dungeon_item_level}), a
 * Recombobulator ({@code rarity_upgrades}), and for a pet its type, rarity and level ({@code petInfo}, "[Lvl N]" in the
 * name), the variant for family ids (books, runes, potions, cakes, hats), and on gear the ability scrolls, an ultimate
 * enchantment and the applied gems, so a stripped Hyperion is never priced against scrolled ones. Other enchantments and
 * reforges are not in it.
 */
public final class AhItemKey {

    private static final Pattern PET_LEVEL = Pattern.compile("^\\[Lvl (\\d{1,3})]");

    private AhItemKey() {
    }

    /** The key of {@code stack} (named {@code plainName}, color codes stripped), or "" when it has no SkyBlock id. */
    public static String of(ItemStack stack, String plainName) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return "";
        }
        CompoundTag tag = data.copyTag();
        String id = tag.getStringOr("id", "");
        if (id.isEmpty()) {
            return "";
        }
        if ("PET".equals(id)) {
            return petKey(tag.getStringOr("petInfo", ""), plainName);
        }
        StringBuilder key = new StringBuilder(id);
        // Ids that name a whole family: the variant is the item. '+' keeps these off AhMarket's by-id fallback.
        String variant = variant(id, tag);
        if (!variant.isEmpty()) {
            key.append("+V:").append(variant);
        }
        int stars = Math.max(tag.getIntOr("upgrade_level", 0), tag.getIntOr("dungeon_item_level", 0));
        if (stars > 0) {
            key.append('*').append(stars);
        }
        if (tag.getIntOr("rarity_upgrades", 0) > 0) {
            key.append("+R");
        }
        if (variant.isEmpty()) {
            addons(tag, key);
        }
        return key.toString();
    }

    private static void addons(CompoundTag tag, StringBuilder key) {
        ListTag scrolls = tag.getListOrEmpty("ability_scroll");
        if (scrolls.size() > 0) {
            List<String> ids = new ArrayList<>(scrolls.size());
            for (int i = 0; i < scrolls.size(); i++) {
                ids.add(scrolls.getStringOr(i, ""));
            }
            Collections.sort(ids);
            key.append("+S:").append(String.join(",", ids));
        }
        CompoundTag ench = tag.getCompoundOrEmpty("enchantments");
        for (String k : ench.keySet()) {
            if (k.startsWith("ultimate_")) {
                key.append("+U:").append(k).append(ench.getIntOr(k, 0));
            }
        }
        CompoundTag gems = tag.getCompoundOrEmpty("gems");
        if (!gems.isEmpty()) {
            List<String> slots = new ArrayList<>(gems.keySet());
            Collections.sort(slots);
            StringBuilder g = new StringBuilder();
            for (String slot : slots) {
                if (slot.equals("unlocked_slots") || slot.equals("formatted")) {
                    continue;
                }
                String v = gems.get(slot) instanceof CompoundTag c ? c.getStringOr("quality", "") : gems.getStringOr(slot, "");
                g.append(g.isEmpty() ? "" : ",").append(slot).append('=').append(v);
            }
            if (!g.isEmpty()) {
                key.append("+G:").append(g);
            }
        }
    }

    private static String variant(String id, CompoundTag tag) {
        return switch (id) {
            case "ENCHANTED_BOOK" -> levels(tag.getCompoundOrEmpty("enchantments"));
            case "RUNE", "UNIQUE_RUNE" -> levels(tag.getCompoundOrEmpty("runes"));
            case "ATTRIBUTE_SHARD" -> levels(tag.getCompoundOrEmpty("attributes"));
            case "POTION" -> tag.getStringOr("potion", "") + tag.getIntOr("potion_level", 0);
            case "NEW_YEAR_CAKE" -> String.valueOf(tag.getIntOr("new_years_cake", 0));
            default -> tag.getStringOr("party_hat_color", tag.getStringOr("party_hat_emoji", ""));
        };
    }

    private static String levels(CompoundTag c) {
        return c.keySet().stream().sorted().map(k -> k + c.getIntOr(k, 0)).collect(Collectors.joining(","));
    }

    /** "PET_GOLDEN_DRAGON_LEGENDARY_L100", or "" when the pet info is unreadable. */
    static String petKey(String petInfo, String plainName) {
        try {
            JsonObject o = JsonParser.parseString(petInfo).getAsJsonObject();
            String type = o.get("type").getAsString();
            String tier = o.has("tier") ? o.get("tier").getAsString() : "";
            String level = "";
            if (plainName != null) {
                Matcher m = PET_LEVEL.matcher(ItemNbt.withoutStar(plainName.trim()));
                if (m.find()) {
                    level = "_L" + m.group(1);
                }
            }
            return ("PET_" + type + "_" + tier + level).toUpperCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    /** Whether the key is a pet's (the flipper leaves pets out: their price rides on held items and experience). */
    public static boolean isPet(String key) {
        return key != null && key.startsWith("PET_");
    }
}
