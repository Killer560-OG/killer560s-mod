package com.killer560.hub.rngmeter;

import com.killer560.hub.itembrowser.SkyblockItemRepository;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Display name to SkyBlock item ID, for pricing items found by scanning a menu ({@link RngMeterOverlay#scanMenu}).
 * Seeded from {@link RngItemData}'s ids; an item missing here shows as unpriceable.
 */
public final class RngItemNames {

    public static final Map<String, String> BY_NAME = build();

    /** An id for a name {@link #BY_NAME} lacks: the one item Hypixel's list gives that name, or a dye by its color. Null if neither. */
    public static String lookup(String name) {
        String id = SkyblockItemRepository.idForName(name);
        return id == null && name.endsWith(" Dye")
                ? "DYE_" + name.substring(0, name.length() - 4).toUpperCase(Locale.US).replace(' ', '_') : id;
    }

    /** Items found by menu scans that {@link RngItemData} lacks. */
    private static Map<String, String> extra() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("Auto Recombobulator", "AUTO_RECOMBOBULATOR");
        map.put("Auto Recombobulator 3000", "AUTO_RECOMBOBULATOR");
        map.put("Dark Orb", "DARK_ORB");
        map.put("Fel Skull", "FEL_SKULL");
        map.put("Giant Tooth", "GIANT_TOOTH");
        map.put("Goldor the Fish", "GOLDOR_THE_FISH");
        map.put("Maxor the Fish", "MAXOR_THE_FISH");
        map.put("Storm the Fish", "STORM_THE_FISH");
        map.put("Implosion", "IMPLOSION_SCROLL");
        map.put("Shadow Warp", "SHADOW_WARP_SCROLL");
        map.put("Wither Shield", "WITHER_SHIELD_SCROLL");
        map.put("Last Breath", "LAST_BREATH");
        map.put("Necromancer Sword", "NECROMANCER_SWORD");
        map.put("Sadan's Brooch", "SADAN_BROOCH");
        map.put("Shadow Assassin Cloak", "SHADOW_ASSASSIN_CLOAK");
        map.put("Soulweaver Gloves", "SOULWEAVER_GLOVES");
        map.put("Spirit Bone", "SPIRIT_BONE");
        map.put("Spirit Mask", "SPIRIT_MASK");
        map.put("Spirit Shortbow", "ITEM_SPIRIT_BOW");
        map.put("Summoning Ring", "SUMMONING_RING");
        map.put("Warped Stone", "AOTE_STONE");
        map.put("Wither Blood", "WITHER_BLOOD");
        map.put("Wither Catalyst", "WITHER_CATALYST");
        map.put("Wither Cloak Sword", "WITHER_CLOAK");
        map.put("Master Skull - Tier 1", "MASTER_SKULL_TIER_1");
        map.put("Master Skull - Tier 2", "MASTER_SKULL_TIER_2");
        map.put("Livid Dye", "DYE_LIVID");
        map.put("Looting V", "ENCHANTMENT_LOOTING_5");
        // Pets use the synthetic PET_<TYPE> id that HypixelMarketPrices.extractItemId builds.
        map.put("[Lvl 1] Spirit", "PET_SPIRIT");
        map.put("[Lvl 1] Guardian", "PET_GUARDIAN");
        map.put("A Beginner's Guide to Pesthunting", "PESTHUNTING_GUIDE");
        // Renamed enchants: the menu shows the new name, the Bazaar product keeps the original id.
        map.put("Drain IV", "ENCHANTMENT_SYPHON_4");
        map.put("Drain V", "ENCHANTMENT_SYPHON_5");
        map.put("Woodsplitter VI", "ENCHANTMENT_ARCANE_6");
        map.put("Gravity VI", "ENCHANTMENT_DRAGON_HUNTER_6");

        // Crystal Nucleus, Frozen Corpses and Slayer rewards; several ids differ from the display name.
        map.put("Aquamarine Crystal", "AQUAMARINE_CRYSTAL");
        map.put("Beheaded Horror", "BEHEADED_HORROR");
        map.put("Blue Goblin Egg", "GOBLIN_EGG_BLUE");
        map.put("Caged Wisp", "CAGED_WISP");
        map.put("Citrine Crystal", "CITRINE_CRYSTAL");
        map.put("Claw Fossil", "CLAW_FOSSIL");
        map.put("Divan Fragment", "DIVAN_FRAGMENT");
        map.put("Dwarven O's Gemstone Grahams", "DWARVEN_OS_GEMSTONE_GRAHAMS");
        map.put("Dwarven O's Metallic Minis", "DWARVEN_OS_METALLIC_MINIS");
        map.put("Festering Maggot", "FESTERING_MAGGOT");
        map.put("Frozen Scute", "FROZEN_SCUTE");
        map.put("Furball", "FURBALL");
        map.put("Gemstone Mixture", "GEMSTONE_MIXTURE");
        map.put("Glacite Amalgamation", "GLACITE_AMALGAMATION");
        map.put("Grizzly Salmon", "GRIZZLY_BAIT");
        map.put("Hamster Wheel", "HAMSTER_WHEEL");
        map.put("Handy Blood Chalice", "HANDY_BLOOD_CHALICE");
        map.put("Hazmat Enderman", "HAZMAT_ENDERMAN");
        map.put("Helix Fossil", "HELIX");
        map.put("Jaderald", "JADERALD");
        map.put("Jasper Crystal", "JASPER_CRYSTAL");
        map.put("Mithril Plate", "MITHRIL_PLATE");
        map.put("Null Atom", "NULL_ATOM");
        map.put("Onyx Crystal", "ONYX_CRYSTAL");
        map.put("Opal Crystal", "OPAL_CRYSTAL");
        map.put("Peridot Crystal", "PERIDOT_CRYSTAL");
        map.put("Pickonimbus 2000", "PICKONIMBUS");
        map.put("Pocket Espresso Machine", "POCKET_ESPRESSO_MACHINE");
        map.put("Precious Pearl", "PRECIOUS_PEARL");
        map.put("Prehistoric Egg", "PREHISTORIC_EGG");
        map.put("Primordial Eye", "PRIMORDIAL_EYE");
        map.put("Quick Claw", "PET_ITEM_QUICK_CLAW");
        map.put("Recall Potion", "RECALL_POTION");
        map.put("Refined Tungsten", "REFINED_TUNGSTEN");
        map.put("Refined Umber", "REFINED_UMBER");
        map.put("Revenant Viscera", "REVENANT_VISCERA");
        map.put("Ruby Crystal", "RUBY_CRYSTAL");
        map.put("Shattered Locket", "SHATTERED_PENDANT");
        map.put("Shredded Sinew", "SHARD_OF_THE_SHREDDED");
        map.put("Shriveled Wasp", "SHRIVELED_WASP");
        map.put("Skeleton Key", "SKELETON_KEY");
        map.put("Summoning Eye", "SUMMONING_EYE");
        map.put("Tarantula Catalyst", "TARANTULA_CATALYST");
        map.put("Tarantula Silk", "TARANTULA_SILK");
        map.put("Transmission Tuner", "TRANSMISSION_TUNER");
        map.put("Tungsten Key", "TUNGSTEN_KEY");
        map.put("Tungsten Plate", "TUNGSTEN_PLATE");
        map.put("Twilight Arrow Poison", "TWILIGHT_ARROW_POISON");
        map.put("Umber Key", "UMBER_KEY");
        map.put("Umber Plate", "UMBER_PLATE");
        map.put("Vial of Venom", "VIAL_OF_VENOM");
        map.put("Flawless Onyx Gemstone", "FLAWLESS_ONYX_GEM");
        map.put("Flawless Aquamarine Gemstone", "FLAWLESS_AQUAMARINE_GEM");
        map.put("Flawless Peridot Gemstone", "FLAWLESS_PERIDOT_GEM");
        map.put("Flawless Citrine Gemstone", "FLAWLESS_CITRINE_GEM");

        map.put("Brick Red Dye", "DYE_BRICK_RED");
        map.put("Byzantium Dye", "DYE_BYZANTIUM");
        map.put("Frostbitten Dye", "DYE_FROSTBITTEN");
        map.put("Matcha Dye", "DYE_MATCHA");
        map.put("Celeste Dye", "DYE_CELESTE");
        map.put("Jade Dye", "DYE_JADE");

        // Slayer shards: Bazaar ids are SHARD_<NAME>.
        map.put("Paragon Shard", "SHARD_PARAGON");
        map.put("Revenant Shard", "SHARD_REVENANT");
        map.put("Primordial Shard", "SHARD_PRIMORDIAL");
        return map;
    }

    private RngItemNames() {
    }

    private static Map<String, String> build() {
        Map<String, String> map = new LinkedHashMap<>();
        for (var category : RngItemData.ALL_CATEGORIES) {
            for (RngItem item : category) {
                map.putIfAbsent(item.name(), item.id());
            }
        }
        map.putAll(extra());
        return map;
    }
}
