package com.killer560.hub.profileviewer.item;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import com.killer560.hub.compat.McItems;

/**
 * Best-effort SkyBlock item id (Bukkit names like INK_SACK:3, or SkyBlock ids) -> a vanilla icon: Bukkit names go through {@link LegacyItems#legacyItem},
 * SkyBlock-only materials get a look-alike, unknown ids render as paper. Display only.
 */
public final class ItemIcons {

    /** Bukkit material names whose 1.8 registry name differs; {@code SPADE}, {@code WOOD_} and {@code GOLD_} tools follow a rule. */
    private static final Map<String, String> BUKKIT_TO_LEGACY = Map.ofEntries(
            Map.entry("INK_SACK", "dye"), Map.entry("RAW_FISH", "fish"), Map.entry("COOKED_FISH", "cooked_fish"),
            Map.entry("LOG_2", "log2"), Map.entry("CARROT_ITEM", "carrot"), Map.entry("POTATO_ITEM", "potato"),
            Map.entry("NETHER_STALK", "nether_wart"), Map.entry("MYCEL", "mycelium"),
            Map.entry("ENDER_STONE", "end_stone"), Map.entry("SULPHUR", "gunpowder"), Map.entry("PORK", "porkchop"),
            Map.entry("GRILLED_PORK", "cooked_porkchop"), Map.entry("RAW_BEEF", "beef"),
            Map.entry("RAW_CHICKEN", "chicken"), Map.entry("WATER_LILY", "waterlily"),
            Map.entry("SEEDS", "wheat_seeds"), Map.entry("SUGAR_CANE", "reeds"), Map.entry("WOOD", "planks"),
            Map.entry("SNOW_BALL", "snowball"), Map.entry("RED_ROSE", "red_flower"),
            Map.entry("LONG_GRASS", "tallgrass"), Map.entry("EXP_BOTTLE", "experience_bottle"),
            Map.entry("COMMAND", "command_block"), Map.entry("ENDER_PORTAL_FRAME", "end_portal_frame"),
            Map.entry("SKULL_ITEM", "skull"), Map.entry("NETHER_BRICK_ITEM", "netherbrick"),
            Map.entry("NETHER_FENCE", "nether_brick_fence"), Map.entry("BRICK", "brick_block"),
            Map.entry("CLAY_BRICK", "brick"), Map.entry("HUGE_MUSHROOM_1", "brown_mushroom_block"),
            Map.entry("HUGE_MUSHROOM_2", "red_mushroom_block"), Map.entry("WATCH", "clock"),
            Map.entry("FIREWORK", "fireworks"), Map.entry("EYE_OF_ENDER", "ender_eye"), Map.entry("SNOW_BLOCK", "snow"),
            Map.entry("STAINED_CLAY", "stained_hardened_clay"), Map.entry("HARD_CLAY", "hardened_clay"),
            Map.entry("SMOOTH_BRICK", "stonebrick"), Map.entry("SMOOTH_STAIRS", "stone_brick_stairs"),
            Map.entry("STEP", "stone_slab"), Map.entry("WOOD_STEP", "wooden_slab"),
            Map.entry("MUSHROOM_SOUP", "mushroom_stew"), Map.entry("LEAVES_2", "leaves2"),
            Map.entry("CARROT_STICK", "carrot_on_a_stick"), Map.entry("SPECKLED_MELON", "speckled_melon"),
            Map.entry("EMPTY_MAP", "map"), Map.entry("MAP", "filled_map"), Map.entry("BOOK_AND_QUILL", "writable_book"),
            Map.entry("ENCHANTMENT_TABLE", "enchanting_table"), Map.entry("WORKBENCH", "crafting_table"),
            Map.entry("DIODE", "repeater"), Map.entry("REDSTONE_COMPARATOR", "comparator"),
            Map.entry("REDSTONE_TORCH_ON", "redstone_torch"), Map.entry("REDSTONE_LAMP_OFF", "redstone_lamp"),
            Map.entry("CAULDRON_ITEM", "cauldron"), Map.entry("BREWING_STAND_ITEM", "brewing_stand"),
            Map.entry("FLOWER_POT_ITEM", "flower_pot"), Map.entry("STORAGE_MINECART", "chest_minecart"),
            Map.entry("POWERED_MINECART", "furnace_minecart"), Map.entry("EXPLOSIVE_MINECART", "tnt_minecart"),
            Map.entry("IRON_BARDING", "iron_horse_armor"), Map.entry("GOLD_BARDING", "golden_horse_armor"),
            Map.entry("DIAMOND_BARDING", "diamond_horse_armor"), Map.entry("LEASH", "lead"),
            Map.entry("THIN_GLASS", "glass_pane"), Map.entry("IRON_FENCE", "iron_bars"),
            Map.entry("WOOD_STAIRS", "oak_stairs"), Map.entry("SPRUCE_WOOD_STAIRS", "spruce_stairs"),
            Map.entry("BIRCH_WOOD_STAIRS", "birch_stairs"), Map.entry("JUNGLE_WOOD_STAIRS", "jungle_stairs"),
            Map.entry("COBBLE_WALL", "cobblestone_wall"), Map.entry("MONSTER_EGG", "spawn_egg"),
            Map.entry("PISTON_BASE", "piston"), Map.entry("PISTON_STICKY_BASE", "sticky_piston"),
            Map.entry("WOOD_DOOR", "wooden_door"), Map.entry("SPRUCE_DOOR_ITEM", "spruce_door"),
            Map.entry("BIRCH_DOOR_ITEM", "birch_door"), Map.entry("JUNGLE_DOOR_ITEM", "jungle_door"),
            Map.entry("ACACIA_DOOR_ITEM", "acacia_door"), Map.entry("DARK_OAK_DOOR_ITEM", "dark_oak_door"),
            Map.entry("TRAP_DOOR", "trapdoor"), Map.entry("WOOD_BUTTON", "wooden_button"),
            Map.entry("STONE_PLATE", "stone_pressure_plate"), Map.entry("WOOD_PLATE", "wooden_pressure_plate"),
            Map.entry("GOLD_PLATE", "light_weighted_pressure_plate"),
            Map.entry("IRON_PLATE", "heavy_weighted_pressure_plate"), Map.entry("RAILS", "rail"),
            Map.entry("POWERED_RAIL", "golden_rail"), Map.entry("JACK_O_LANTERN", "lit_pumpkin"),
            Map.entry("GOLD_RECORD", "record_13"), Map.entry("GREEN_RECORD", "record_cat"),
            Map.entry("RECORD_3", "record_blocks"), Map.entry("RECORD_4", "record_chirp"),
            Map.entry("RECORD_5", "record_far"), Map.entry("RECORD_6", "record_mall"),
            Map.entry("RECORD_7", "record_mellohi"), Map.entry("RECORD_8", "record_stal"),
            Map.entry("RECORD_9", "record_strad"), Map.entry("RECORD_10", "record_ward"),
            Map.entry("RECORD_11", "record_11"), Map.entry("RECORD_12", "record_wait"));
    private static final java.util.regex.Pattern BUKKIT_GEAR = java.util.regex.Pattern
            .compile("(wood|gold)_(sword|axe|pickaxe|hoe|shovel|helmet|chestplate|leggings|boots)");

    private static final Map<String, Item> SKYBLOCK = Map.ofEntries(
            Map.entry("MUSHROOM_COLLECTION", Items.RED_MUSHROOM), Map.entry("GEMSTONE_COLLECTION", Items.AMETHYST_SHARD),
            Map.entry("MITHRIL_ORE", Items.PRISMARINE_CRYSTALS), Map.entry("HARD_STONE", Items.STONE),
            Map.entry("UMBER", McItems.BROWN_TERRACOTTA), Map.entry("TUNGSTEN", Items.CLAY), Map.entry("GLACITE", Items.PACKED_ICE),
            Map.entry("CHILI_PEPPER", McItems.RED_DYE), Map.entry("MOONFLOWER", Items.BLUE_ORCHID), Map.entry("WILD_ROSE", Items.ROSE_BUSH),
            Map.entry("SEA_LUMIES", Items.SEA_PICKLE), Map.entry("RUBY_VEILSHROOM", Items.CRIMSON_FUNGUS), Map.entry("VINESAP", Items.VINE),
            Map.entry("LUSHLILAC", Items.LILAC), Map.entry("HELIX_LOG", Items.WARPED_STEM), Map.entry("FIG_LOG", Items.STRIPPED_JUNGLE_LOG),
            Map.entry("TENDER_WOOD", Items.OAK_PLANKS), Map.entry("LOTUS", Items.PINK_PETALS), Map.entry("MAGMA_FISH", Items.COD),
            Map.entry("WILTED_BERBERIS", Items.DEAD_BUSH), Map.entry("METAL_HEART", Items.HEART_OF_THE_SEA),
            Map.entry("CADUCOUS_STEM", Items.TWISTING_VINES), Map.entry("AGARICUS_CAP", Items.RED_MUSHROOM_BLOCK),
            Map.entry("HEMOVIBE", Items.REDSTONE), Map.entry("HALF_EATEN_CARROT", Items.CARROT), Map.entry("TIMITE", McItems.PURPLE_DYE),
            Map.entry("SULPHUR_ORE", Items.GLOWSTONE_DUST), Map.entry("GEMSTONE_POWDER", McItems.PINK_DYE));

    private static final Map<String, ItemStack> CACHE = new ConcurrentHashMap<>();

    private ItemIcons() {
    }

    private static final Map<String, ItemStack> COLLECTION_CACHE = new ConcurrentHashMap<>();

    /** A collection's icon: what Hypixel's Collections menu draws, from the pre-pack look table, else the look-alike of {@link #forId}. */
    public static ItemStack collectionIcon(String id) {
        if (COLLECTION_CACHE.size() > 256) {
            COLLECTION_CACHE.clear();
        }
        return COLLECTION_CACHE.computeIfAbsent(id, k -> {
            com.killer560.hub.packdisabler.ItemLooks.Look look = com.killer560.hub.packdisabler.ItemLooks.get(k);
            if (look == null) return forId(k);
            Item vanilla = com.killer560.hub.packdisabler.ItemLooks.vanillaItem(look);
            ItemStack stack = new ItemStack(vanilla != null ? vanilla : look.skinHash() != null ? Items.PLAYER_HEAD : Items.PAPER);
            return com.killer560.hub.packdisabler.ItemLooks.applyLook(stack, k) || vanilla != null ? stack : forId(k);
        });
    }

    public static ItemStack forId(String id) {
        if (id == null || id.isEmpty()) return new ItemStack(Items.PAPER);
        if (CACHE.size() > 2048) {
            CACHE.clear();
        }
        return CACHE.computeIfAbsent(id, ItemIcons::resolve);
    }

    /** The real catalog look of a SkyBlock id from the item catalog already on disk (fetched only while the Item Browser is on), else the look-alike of {@link #forId}. Not cached. */
    public static ItemStack catalogIcon(String skyblockId) {
        try {
            com.killer560.hub.itembrowser.SkyblockItemEntry entry = com.killer560.hub.itembrowser.SkyblockItemRepository.findOnDisk(skyblockId);
            if (entry == null && com.killer560.hub.itembrowser.ItemBrowserConfig.getInstance().isEnabled()) {
                entry = com.killer560.hub.itembrowser.SkyblockItemRepository.findById(skyblockId);
            }
            if (entry != null) {
                return com.killer560.hub.itembrowser.SkyblockItemStackFactory.build(entry);
            }
        } catch (Exception ignored) {
            // fall through to the offline look-alike
        }
        return forId(skyblockId);
    }

    public static ItemStack forItem(String vanillaId) {
        Item item = lookup(vanillaId);
        return new ItemStack(item == null ? Items.PAPER : item);
    }

    private static ItemStack resolve(String rawId) {
        try {
            String id = rawId.toUpperCase(Locale.ROOT);
            boolean enchanted = false;
            if (id.startsWith("ENCHANTED_") && !SKYBLOCK.containsKey(id)) {
                id = id.substring("ENCHANTED_".length());
                enchanted = true;
                if (id.endsWith("_BLOCK") && lookup(id.toLowerCase(Locale.ROOT)) == null) {
                    id = id.substring(0, id.length() - "_BLOCK".length());
                }
            }
            Item item = SKYBLOCK.get(id);
            if (item == null) {
                String base = id;
                int damage = 0;
                int colon = id.indexOf(':');
                if (colon > 0) {
                    base = id.substring(0, colon);
                    try {
                        damage = Integer.parseInt(id.substring(colon + 1));
                    } catch (NumberFormatException ignored) {
                    }
                }
                item = bukkitItem(base, damage);
            }
            ItemStack stack = new ItemStack(item == null ? Items.PAPER : item);
            if (enchanted) {
                stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            }
            return stack;
        } catch (Exception e) {
            return new ItemStack(Items.PAPER);
        }
    }

    /** A Bukkit material and 1.8 damage value ({@code INK_SACK}, 4) -> the modern item (lapis lazuli); null if none. */
    public static Item bukkitItem(String material, int damage) {
        if (material == null || material.isBlank()) return null;
        String name = BUKKIT_TO_LEGACY.get(material);
        if (name == null) {
            name = material.toLowerCase(Locale.ROOT).replace("_spade", "_shovel");
            java.util.regex.Matcher gear = BUKKIT_GEAR.matcher(name);
            if (gear.matches()) name = (gear.group(1).equals("wood") ? "wooden_" : "golden_") + gear.group(2);
        }
        Item item = LegacyItems.legacyItem(name, damage);
        if (item == null && damage != 0) item = LegacyItems.legacyItem(name, 0);
        return item != null ? item : lookup(material.toLowerCase(Locale.ROOT));
    }

    private static Item lookup(String name) {
        if (name == null) return null;
        Identifier id = Identifier.tryParse(name.contains(":") ? name : "minecraft:" + name);
        if (id == null) return null;
        Optional<Item> item = BuiltInRegistries.ITEM.getOptional(id);
        return item.isPresent() && item.get() != Items.AIR ? item.get() : null;
    }
}
