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

import com.killer560.hub.profileviewer.item.ItemIcons;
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
 *   <li>Otherwise the vanilla item of the legacy Bukkit {@code material} and damage value
 *   ({@link ItemIcons#bukkitItem}), or {@code minecraft:paper} if nothing resolves.</li>
 * </ul>
 */
public final class SkyblockItemStackFactory {

    private SkyblockItemStackFactory() {
    }

    /** Only the fields {@link #build} reads: the cache key, so a catalog refresh that changes an item's skin or material
     *  invalidates correctly even though {@code entry.id()} did not change. */
    private record VisualKey(String skinValue, String skinSignature, String material, String itemModel,
            boolean packDisabled, Integer dyeColor, int durability) {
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
                entry.dyeColor(), entry.durability());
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
        Item base = resolveMaterialItem(entry.material(), entry.durability());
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

        // A head Hypixel sends without its skin would draw as Steve.
        if (base == Items.PLAYER_HEAD) {
            ItemLooks.applyLook(stack, entry.id());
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
            return Math.max(1, Math.min(64, resolveMaterialItem(material, 0).getDefaultMaxStackSize()));
        } catch (Exception e) {
            return 64;
        }
    }

    private static Item resolveMaterialItem(String material, int durability) {
        Item item = ItemIcons.bukkitItem(material, durability);
        return item != null ? item : Items.PAPER;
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
