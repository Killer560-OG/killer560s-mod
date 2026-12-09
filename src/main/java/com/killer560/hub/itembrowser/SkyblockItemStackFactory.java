package com.killer560.hub.itembrowser;

import com.killer560.hub.packdisabler.ItemLooks;
import com.google.common.collect.HashMultimap;
import com.google.common.collect.Multimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Builds a representative {@link ItemStack} for a {@link SkyblockItemEntry} for the item browser:
 * <ul>
 *   <li>A {@code skin} (player-head cosmetics, ~2800 items) becomes a {@link ResolvableProfile} from the item's texture blob.</li>
 *   <li>An {@code item_model} (Hypixel's per-item model override) is set via the {@code minecraft:item_model} component; it
 *   renders only while Hypixel's own resource pack is loaded.</li>
 *   <li>Otherwise a vanilla item from the legacy Bukkit {@code material} id, through {@link #LEGACY_MATERIAL_REMAP} or a
 *   lowercase registry lookup, or {@code minecraft:paper} if nothing resolves.</li>
 * </ul>
 */
public final class SkyblockItemStackFactory {

    /** Legacy Bukkit {@code Material} names (what Hypixel's resource reports) that don't match this version's registry id;
     *  anything not listed is tried as a direct lowercase lookup. */
    private static final Map<String, String> LEGACY_MATERIAL_REMAP = Map.ofEntries(
            Map.entry("GOLD_SWORD", "golden_sword"),
            Map.entry("GOLD_AXE", "golden_axe"),
            Map.entry("GOLD_PICKAXE", "golden_pickaxe"),
            Map.entry("GOLD_HOE", "golden_hoe"),
            Map.entry("GOLD_SPADE", "golden_shovel"),
            Map.entry("GOLD_BOOTS", "golden_boots"),
            Map.entry("GOLD_CHESTPLATE", "golden_chestplate"),
            Map.entry("GOLD_LEGGINGS", "golden_leggings"),
            Map.entry("GOLD_HELMET", "golden_helmet"),
            Map.entry("WOOD_SWORD", "wooden_sword"),
            Map.entry("WOOD_AXE", "wooden_axe"),
            Map.entry("WOOD_PICKAXE", "wooden_pickaxe"),
            Map.entry("WOOD_HOE", "wooden_hoe"),
            Map.entry("WOOD_SPADE", "wooden_shovel"),
            Map.entry("EMPTY_MAP", "map"),
            Map.entry("MAP", "filled_map"),
            Map.entry("RAW_FISH", "cod"),
            Map.entry("COOKED_FISH", "cooked_cod"),
            Map.entry("INK_SACK", "black_dye"),
            Map.entry("SULPHUR", "gunpowder"),
            Map.entry("WATCH", "clock"),
            Map.entry("BOAT", "oak_boat"),
            Map.entry("GRILLED_PORK", "cooked_porkchop"),
            Map.entry("PORK", "porkchop"),
            Map.entry("HUGE_MUSHROOM_1", "red_mushroom_block"),
            Map.entry("HUGE_MUSHROOM_2", "brown_mushroom_block"),
            Map.entry("STORAGE_MINECART", "chest_minecart"),
            Map.entry("EXPLOSIVE_MINECART", "tnt_minecart"),
            Map.entry("SNOW_BALL", "snowball"),
            Map.entry("GLASS_BOTTLE", "glass_bottle"),
            Map.entry("SPECKLED_MELON", "glistering_melon_slice"),
            Map.entry("MELON", "melon_slice"),
            Map.entry("MAGMA_CREAM", "magma_cream"),
            Map.entry("EYE_OF_ENDER", "ender_eye"),
            Map.entry("BREWING_STAND_ITEM", "brewing_stand"),
            Map.entry("CAULDRON_ITEM", "cauldron"),
            Map.entry("FIREWORK", "firework_rocket"),
            Map.entry("FIREWORK_CHARGE", "firework_star"),
            Map.entry("NETHER_STALK", "nether_wart"),
            Map.entry("SUGAR_CANE", "sugar_cane"),
            Map.entry("CARROT_STICK", "carrot_on_a_stick"),
            Map.entry("QUARTZ", "quartz"),
            Map.entry("IRON_FENCE", "iron_bars"),
            Map.entry("THIN_GLASS", "glass_pane"),
            Map.entry("WOOD_STEP", "oak_slab"),
            Map.entry("STEP", "stone_slab"),
            Map.entry("BURNING_FURNACE", "furnace")
    );

    private SkyblockItemStackFactory() {
    }

    /** Only the fields {@link #build} reads: the cache key, so a catalog refresh that changes an item's skin or material
     *  invalidates correctly even though {@code entry.id()} did not change. */
    private record VisualKey(String skinValue, String skinSignature, String material, String itemModel,
            boolean packDisabled, Integer dyeColor) {
    }

    /** Called once per visible grid cell every frame; the built stack is a pure function of the entry's visual fields, so it
     *  is cached instead of building a fresh {@code GameProfile}/{@code UUID.randomUUID()} per frame. */
    private static final Map<VisualKey, ItemStack> BUILD_CACHE = new ConcurrentHashMap<>();

    /** A pack disabler (ours or another mod's) is on, so items show their plain looks (set by Pack Disabler). */
    private static java.util.function.BooleanSupplier packsOff = () -> false;

    public static void packsOff(java.util.function.BooleanSupplier off) {
        packsOff = off;
    }

    public static boolean packsOff() {
        return packsOff.getAsBoolean();
    }

    public static ItemStack build(SkyblockItemEntry entry) {
        VisualKey key = new VisualKey(entry.skinValue(), entry.skinSignature(), entry.material(), entry.itemModel(),
                entry.itemModel() != null && packsOff.getAsBoolean(),
                entry.dyeColor());
        ItemStack cached = BUILD_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        ItemStack stack = buildUncached(entry);
        BUILD_CACHE.put(key, stack);
        return stack;
    }

    private static ItemStack buildUncached(SkyblockItemEntry entry) {
        if (entry.skinValue() != null) {
            ItemStack stack = new ItemStack(Items.PLAYER_HEAD);
            Multimap<String, Property> backing = HashMultimap.create();
            backing.put("textures", new Property("textures", entry.skinValue(), entry.skinSignature()));
            PropertyMap properties = new PropertyMap(backing);
            // The UUID is DERIVED FROM THE TEXTURE, not random: Minecraft caches a resolved skin against the profile's UUID,
            // so a random one per call missed every time, started another async resolve and flashed the Steve fallback.
            // A texture-derived UUID is stable for the life of the item and across restarts.
            GameProfile profile = new GameProfile(
                    UUID.nameUUIDFromBytes(entry.skinValue().getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    "SkyblockItem", properties);
            stack.set(DataComponents.PROFILE, ResolvableProfile.createResolved(profile));
            return stack;
        }

        // A vanilla item_model (InfiniBoom TNT: material PAPER, model minecraft:tnt) IS the item to draw, pack or no pack.
        Identifier vanillaModel = entry.itemModel() == null ? null : Identifier.tryParse(entry.itemModel());
        Item named = vanillaModel != null && "minecraft".equals(vanillaModel.getNamespace())
                ? BuiltInRegistries.ITEM.getOptional(vanillaModel).orElse(Items.AIR) : Items.AIR;
        if (named != Items.AIR) {
            return new ItemStack(named);
        }
        Item base = resolveMaterialItem(entry.material());
        ItemStack stack = new ItemStack(base);

        // With a pack disabler active Hypixel's pack never loads, so tagging item_model would show a broken model; skip
        // the tag and use the item's pre-pack look from the shared table, the same answer the game and the Bazaar give.
        if (entry.itemModel() != null && packsOff.getAsBoolean()) {
            ItemLooks.applyLook(stack, entry.id());
        } else if (entry.itemModel() != null) {
            Identifier modelId = Identifier.tryParse(entry.itemModel());
            if (modelId != null) {
                stack.set(DataComponents.ITEM_MODEL, modelId);
            }
        }

        // Leather armor: Hypixel's "color" (see DyeColors); without DYED_COLOR the leather layer draws the default brown.
        if (entry.dyeColor() != null && entry.material() != null && entry.material().startsWith("LEATHER")) {
            stack.set(DataComponents.DYED_COLOR, new DyedItemColor(entry.dyeColor()));
        }
        return stack;
    }

    /**
     * How many of a catalog entry's {@code material} fit in one slot by the VANILLA item it resolves to, for the
     * Bazaar-to-NPC Flipper's purchase sizing. Not Hypixel's figure (the catalog does not expose it): vanilla is the smaller
     * number where they differ (ender pearls 16), so a buy sized off this under-fills rather than over-fills.
     *
     * @return 1..64, or 64 when {@code material} is null/unresolvable.
     */
    public static int materialMaxStackSize(String material) {
        if (material == null || material.isBlank()) {
            return 64;
        }
        try {
            return Math.max(1, Math.min(64, resolveMaterialItem(material).getDefaultMaxStackSize()));
        } catch (Exception e) {
            return 64;
        }
    }

    private static Item resolveMaterialItem(String material) {
        if ("SKULL_ITEM".equals(material) || "SKELETON_SKULL_ITEM".equals(material)) {
            return Items.PLAYER_HEAD;
        }
        String remapped = LEGACY_MATERIAL_REMAP.get(material);
        String path = remapped != null ? remapped : material.toLowerCase(Locale.ROOT);
        Item item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(path));
        return item != Items.AIR ? item : Items.PAPER;
    }

    /** Hypixel Skyblock rarity color for a {@code tier} value (shared by the hover tooltip and the craft popup). */
    public static String tierColorCode(String tier) {
        if (tier == null) {
            return "§f";
        }
        return switch (tier.toUpperCase(Locale.ROOT)) {
            case "COMMON" -> "§f";
            case "UNCOMMON" -> "§a";
            case "RARE" -> "§9";
            case "EPIC" -> "§5";
            case "LEGENDARY" -> "§6";
            case "MYTHIC" -> "§d";
            case "DIVINE" -> "§b";
            case "SPECIAL", "VERY_SPECIAL" -> "§c";
            case "ADMIN" -> "§4";
            default -> "§f";
        };
    }

    /** {@code REFORGE_STONE} -> {@code Reforge Stone}. */
    public static String niceCategory(String category) {
        if (category == null || category.isBlank()) {
            return "";
        }
        String[] words = category.toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (w.isEmpty()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }
}
