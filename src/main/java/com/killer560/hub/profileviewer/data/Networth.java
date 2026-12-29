package com.killer560.hub.profileviewer.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.profileviewer.item.LegacyItems;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.nbt.CompoundTag;
import com.killer560.hub.pricetooltip.ItemKeys;
import com.killer560.hub.pricetooltip.ItemValueCalc;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.pricetooltip.PriceTooltipConfig;
import com.killer560.hub.util.ItemNbt;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Networth estimate in skyblock-pv's category split. Every stack is valued by the Price Tooltip's Est. Item Value calculator (in its
 * Value Mode, so both show one number) times the count; an item with no base price falls back to the Bazaar price from the shared price feed,
 * else the lowest BIN. A second non-cosmetic total (see isCosmeticItem) comes from the same pass.
 */
public final class Networth {

    public record Category(String name, long total, List<Map.Entry<String, Long>> top) {
    }

    /**
     * {@code total}/{@code categories} count everything; the {@code nonCosmetic} ones leave out cosmetic value.
     * {@code calcReady} is false when the Price Tooltip's price table was still empty (so items fell back to base prices).
     */
    public record Result(long total, List<Category> categories, int bazaarPrices, int binPrices, boolean museumIncluded,
                         long totalNonCosmetic, List<Category> categoriesNonCosmetic, boolean calcReady,
                         long totalNonSoulbound, List<Category> categoriesNonSoulbound) {
        public long total(boolean nonCosmetic) { return total(nonCosmetic ? NetworthView.NON_COSMETIC : NetworthView.ALL); }

        public List<Category> categories(boolean nonCosmetic) { return categories(nonCosmetic ? NetworthView.NON_COSMETIC : NetworthView.ALL); }

        public long total(NetworthView v) {
            return v == NetworthView.NON_COSMETIC ? totalNonCosmetic : v == NetworthView.NON_SOULBOUND ? totalNonSoulbound : total;
        }

        public List<Category> categories(NetworthView v) {
            return v == NetworthView.NON_COSMETIC ? categoriesNonCosmetic : v == NetworthView.NON_SOULBOUND ? categoriesNonSoulbound : categories;
        }
    }

    /** One stack's value: {@code total} for the whole stack, {@code cosmetic} the part of it that is cosmetic. */
    public record ItemValue(double total, double cosmetic, boolean soulbound) {
        static final ItemValue ZERO = new ItemValue(0, 0, false);
    }

    /** True when a finished result should be calculated again: Bazaar prices or the item price table arrived since. */
    public static boolean stale(Result r) {
        return r.bazaarPrices() == 0 && bazaarCount() > 0 || !r.calcReady() && PriceData.lowestBinCount() > 0;
    }

    /** Accumulates one category's per-item values three ways: all of it, without cosmetics, and without soulbound. */
    private static final class Acc {
        final String name;
        final Map<String, Long> all = new LinkedHashMap<>();
        final Map<String, Long> non = new LinkedHashMap<>();
        final Map<String, Long> tradable = new LinkedHashMap<>();

        Acc(String name) {
            this.name = name;
        }

        void add(String label, double total, double cosmetic) {
            add(label, total, cosmetic, false);
        }

        void add(String label, double total, double cosmetic, boolean soulbound) {
            if (total > 0) {
                all.merge(label, (long) total, Long::sum);
                if (!soulbound) {
                    tradable.merge(label, (long) total, Long::sum);
                }
            }
            if (total - cosmetic > 0) {
                non.merge(label, (long) (total - cosmetic), Long::sum);
            }
        }
    }

    private Networth() {
    }

    public static Result calculate(SbProfile p, SbProfile.Inventories inv, ProfileExtras extras, Map<String, Double> lbin,
                                   List<ItemStack> museumItems) {
        return calculate(p, inv, extras, lbin, museumItems, PriceData.Pricing.ITEM_VALUE);
    }

    /** Prices every item by {@code pricing} (set for this thread only while it runs, so the Price Tooltip is untouched). */
    public static Result calculate(SbProfile p, SbProfile.Inventories inv, ProfileExtras extras, Map<String, Double> lbin,
                                   List<ItemStack> museumItems, PriceData.Pricing pricing) {
        PriceData.Pricing old = PriceData.usePricing(pricing);
        try {
            return calc(p, inv, extras, lbin, museumItems);
        } finally {
            PriceData.usePricing(old);
        }
    }

    private static Result calc(SbProfile p, SbProfile.Inventories inv, ProfileExtras extras, Map<String, Double> lbin,
                               List<ItemStack> museumItems) {
        Map<String, Double> bins = lbin == null ? Map.of() : lbin;
        PriceData.touchFromOtherFeature();
        if (PriceData.pricing() == PriceData.Pricing.ITEM_VALUE) {
            com.killer560.hub.rngmeter.HypixelMarketPrices.FEED.used(); // price() reads it; stale() runs this again once it lands
        }
        boolean ready = PriceData.lowestBinCount() > 0;
        List<Acc> cats = new ArrayList<>();
        Acc currency = new Acc("Purse / Bank");
        currency.add("Purse", p.purse, 0);
        if (p.bank > 0) {
            currency.add("Profile Bank", p.bank, 0);
        }
        if (p.personalBank > 0) {
            currency.add("Solo Bank", p.personalBank, 0);
        }
        cats.add(currency);
        if (inv != null) {
            cats.add(items("Inventory", inv.inventory(), bins));
            List<ItemStack> armor = new ArrayList<>(inv.armor());
            cats.add(items("Armor", armor, bins));
            cats.add(items("Equipment", inv.equipment(), bins));
            // SbProfile.fillWornSet shows the worn armor's own stacks in the wardrobe: price them once, under Armor.
            List<ItemStack> wardrobe = flatten(inv.wardrobe());
            wardrobe.removeIf(s -> !s.isEmpty() && armor.stream().anyMatch(a -> a == s));
            cats.add(items("Wardrobe", wardrobe, bins));
            cats.add(items("Ender Chest", flatten(inv.enderChest()), bins));
            List<ItemStack> bp = new ArrayList<>();
            for (SbProfile.Backpack b : inv.backpacks()) {
                bp.addAll(b.items());
            }
            cats.add(items("Backpacks", bp, bins));
            // The API bag lists only owned accessories, and a toggled-off one (accessory_disabled: 1) stays in it and keeps counting.
            cats.add(items("Accessory Bag", flatten(inv.accessories()), bins));
            List<ItemStack> rift = p == null ? null : p.riftAccessories();
            if (rift != null) {
                cats.add(items("Rift Accessory Bag", rift, bins));
            }
            cats.add(items("Personal Vault", inv.personalVault(), bins));
            List<ItemStack> bags = new ArrayList<>(inv.fishingBag());
            bags.addAll(inv.quiver());
            bags.addAll(inv.potionBag());
            cats.add(items("Bags", bags, bins));
        }
        if (extras != null) {
            Acc sacks = new Acc("Sacks");
            for (Map.Entry<String, Long> e : extras.misc.sacks().entrySet()) {
                double unit = price(e.getKey(), bins);
                if (unit > 0) {
                    double v = unit * e.getValue();
                    sacks.add(SbProfile.titleCase(e.getKey()), v, isCosmeticItem(e.getKey()) ? v : 0);
                }
            }
            cats.add(sacks);
            Acc essence = new Acc("Essence");
            for (Map.Entry<String, Long> e : extras.misc.essence().entrySet()) {
                double unit = price("ESSENCE_" + e.getKey().toUpperCase(Locale.ROOT), bins);
                if (unit > 0) {
                    essence.add(SbProfile.titleCase(e.getKey()) + " Essence", unit * e.getValue(), 0);
                }
            }
            cats.add(essence);
        }
        Acc pets = new Acc("Pets");
        for (SbProfile.Pet pet : p.pets) {
            // The Price Tooltip's pet value, so both always agree; the old level-blind reference price only while that table has no price for the pet.
            ItemValueCalc.Result r = ItemValueCalc.pet(pet.info, PriceTooltipConfig.getInstance().getValueMode());
            double v = r.total();
            double skin = 0;
            for (ItemValueCalc.Part part : r.parts()) {
                if (part.label().equals("Pet Skin")) skin += part.value();
            }
            if (v <= 0) {
                v = petPrice(pet.type, pet.tier, bins);
                if (pet.heldItem != null) {
                    v += price(pet.heldItem, bins);
                }
                if (pet.skin != null) {
                    skin = price("PET_SKIN_" + pet.skin, bins);
                    v += skin;
                }
            }
            pets.add(pet.displayName() + " (" + SbProfile.titleCase(pet.tier) + ")", v, skin);
        }
        cats.add(pets);
        if (museumItems != null) {
            Acc museum = items("Museum", museumItems, bins);
            museum.tradable.clear(); // donated items cannot be taken back out or sold
            cats.add(museum);
        }
        List<Category> all = new ArrayList<>();
        List<Category> non = new ArrayList<>();
        List<Category> tradable = new ArrayList<>();
        long total = 0;
        long totalNon = 0;
        long totalTrade = 0;
        for (Acc c : cats) {
            Category a = category(c.name, c.all);
            Category n = category(c.name, c.non);
            all.add(a);
            non.add(n);
            Category t = category(c.name, c.tradable);
            tradable.add(t);
            total += a.total();
            totalNon += n.total();
            totalTrade += t.total();
        }
        all.sort((x, y) -> Long.compare(y.total(), x.total()));
        non.sort((x, y) -> Long.compare(y.total(), x.total()));
        tradable.sort((x, y) -> Long.compare(y.total(), x.total()));
        return new Result(total, all, bazaarCount(), bins.size(), museumItems != null, totalNon, non, ready, totalTrade, tradable);
    }

    private static List<ItemStack> flatten(List<List<ItemStack>> pages) {
        List<ItemStack> out = new ArrayList<>();
        for (List<ItemStack> page : pages) {
            out.addAll(page);
        }
        return out;
    }

    private static Acc items(String name, List<ItemStack> stacks, Map<String, Double> bins) {
        Acc acc = new Acc(name);
        for (ItemStack s : stacks) {
            if (s == null || s.isEmpty()) continue;
            ItemValue v = itemValue(s, bins);
            acc.add(s.getHoverName().getString(), v.total(), v.cosmetic(), v.soulbound());
        }
        return acc;
    }

    private static Category category(String name, Map<String, Long> values) {
        long total = 0;
        List<Map.Entry<String, Long>> list = new ArrayList<>(values.entrySet());
        for (Map.Entry<String, Long> e : list) {
            total += e.getValue();
        }
        list.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        return new Category(name, total, list.size() > 8 ? new ArrayList<>(list.subList(0, 8)) : list);
    }

    /** Part labels of {@link ItemValueCalc} that are cosmetic: dye, armor/helmet skin, rune, and a pet's skin. */
    private static final java.util.Set<String> COSMETIC_PARTS = java.util.Set.of("Dye", "Skin", "Rune", "Pet Skin");

    /** Items that are only cosmetic, valued entirely as cosmetic: what Hypixel's item list calls so (many skin ids do not say SKIN), and by id
     *  pet skins, dyes, runes and skins, for ids that list does not have or while it is not loaded. */
    public static boolean isCosmeticItem(String id) {
        if (id == null || id.isEmpty()) return false;
        String u = id.toUpperCase(Locale.ROOT);
        if (u.endsWith("_SACK") || u.equals("ALLIGATOR_SKIN") || u.equals("WEREWOLF_SKIN")) return false; // the rune sacks and two mob drops
        PriceData.ItemInfo info = PriceData.item(u);
        if (info != null && info.cosmetic()) return true;
        return u.startsWith("PET_SKIN_") || u.startsWith("DYE_") || u.equals("RUNE") || u.equals("UNIQUE_RUNE")
                || u.startsWith("RUNE_") || u.contains("_RUNE") || u.startsWith("SKIN_") || u.contains("_SKIN")
                || u.endsWith("_PERSONALITY");
    }

    /** One stack's value: Est. Item Value per unit times the count (a pet counts once), falling back to the plain base-price lookup where the calculator has no base price. */
    public static ItemValue itemValue(ItemStack s, Map<String, Double> bins) {
        String id = LegacyItems.skyblockId(s);
        if (id.isEmpty()) return ItemValue.ZERO;
        boolean pet = "PET".equals(id);
        int count = pet ? 1 : Math.max(1, s.getCount());
        double unit = 0;
        double cosmetic = 0;
        boolean hasBase = false;
        try {
            CompoundTag tag = ItemNbt.view(s);
            if (tag != null && tag.contains("id")) {
                String key = ItemKeys.priceKey(tag, s.getHoverName().getString());
                if (key != null) {
                    ItemValueCalc.Result r = ItemValueCalc.compute(tag, key, PriceTooltipConfig.getInstance().getValueMode());
                    for (ItemValueCalc.Part part : r.parts()) {
                        if (part.label().startsWith("Base")) { // a pet's is "Base (Lvl N)"
                            hasBase = true;
                        } else if (COSMETIC_PARTS.contains(part.label())) {
                            cosmetic += part.value();
                        }
                    }
                    unit = r.total();
                }
            }
        } catch (Throwable ignored) {
            unit = 0;
            cosmetic = 0;
            hasBase = false;
        }
        if (!hasBase) {
            double base;
            if (pet) {
                CustomData data = s.get(DataComponents.CUSTOM_DATA);
                String info = data == null ? "" : data.copyTag().getStringOr("petInfo", "");
                try {
                    JsonObject o = JsonParser.parseString(info).getAsJsonObject();
                    base = petPrice(SbProfile.str(o, "type", ""), SbProfile.str(o, "tier", "COMMON"), bins);
                } catch (Exception e) {
                    base = 0;
                }
            } else {
                base = price(id, bins);
            }
            unit += base;
        }
        double total = unit * count;
        boolean soulbound = isSoulbound(s);
        if (isCosmeticItem(id) || loreHas(s, "COSMETIC")) return new ItemValue(total, total, soulbound); // the rarity line: "MYTHIC COSMETIC"
        return new ItemValue(total, Math.min(total, cosmetic * count), soulbound);
    }

    /** Soulbound or Co-op Soulbound in the lore, or donated to the Museum. */
    static boolean isSoulbound(ItemStack s) {
        CompoundTag tag = ItemNbt.view(s);
        return ItemNbt.isSoulbound(s) || tag != null && tag.contains("donated_museum");
    }

    private static boolean loreHas(ItemStack s, String word) {
        return ItemNbt.lore(s).stream().anyMatch(l -> l.contains(word));
    }

    private static double petPrice(String type, String tier, Map<String, Double> bins) {
        if (type == null || type.isEmpty() || PriceData.pricing() == PriceData.Pricing.NPC_SELL) return 0;
        Double v = bins.get(type.toUpperCase(Locale.ROOT) + ";" + LevelTables.rarityIndex(tier));
        return v == null ? 0 : v;
    }

    /** Bazaar first (shared RNG-meter price cache), then lowest BIN. */
    public static double price(String id, Map<String, Double> bins) {
        if (id == null || id.isEmpty()) return 0;
        String key = id.toUpperCase(Locale.ROOT);
        if (PriceData.pricing() != PriceData.Pricing.ITEM_VALUE) return PriceData.unitPrice(key);
        try {
            Long bz = com.killer560.hub.rngmeter.HypixelMarketPrices.SHARED.getPrice(
                    new com.killer560.hub.rngmeter.RngItem("", "", key, com.killer560.hub.rngmeter.RngSource.BAZAAR, 0, false));
            if (bz != null && bz > 0) return bz;
        } catch (Throwable ignored) {
        }
        Double v = bins.get(key);
        return v == null ? 0 : v;
    }

    public static int bazaarCount() {
        try {
            return com.killer560.hub.rngmeter.HypixelMarketPrices.SHARED.getBazaarPriceCount();
        } catch (Throwable t) {
            return 0;
        }
    }
}
