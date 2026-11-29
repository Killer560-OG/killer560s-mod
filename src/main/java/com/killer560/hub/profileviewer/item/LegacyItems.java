package com.killer560.hub.profileviewer.item;

import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Multimap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import com.mojang.serialization.Dynamic;
import com.killer560.hub.packdisabler.ItemLooks;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.item.component.TooltipDisplay;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hypixel API inventory blobs ({@code {"type":0,"data":"<base64 gzipped NBT>"}}) -> modern ItemStacks.
 * <p>
 * The approach mirrors meowdding item-data-fixer's {@code LegacyDataFixer} (what skyblock-pv uses):
 * resolve the 1.8 numeric id + Damage to a modern item, then map the handful of legacy tag fields
 * Skyblock actually uses onto data components (name, lore, skull texture, leather color, glint,
 * ExtraAttributes as custom_data). Instead of hand-copying its 1000-line id table, the id resolution runs
 * vanilla's own DataFixer chain from 1.8 to this version ({@link #upgrade}), so every rename since is covered.
 * <p>
 * Since Hypixel's item-model packs a blob entry also carries {@code components."minecraft:item_model"} beside the
 * 1.8 id, and that id is often just paper (InfiniBoom TNT is paper drawn with {@code minecraft:tnt}): see
 * {@link #applyModel}.
 */
public final class LegacyItems {

    /** The data version vanilla assumes for item data that names none: 1.8's numeric ids and damage values. */
    private static final int LEGACY_DATA_VERSION = 99;
    private static final int MAX_ITEM_CACHE = 4096;
    /** "id.damage" -> the modern item ({@link Items#AIR} = none), so the DataFixer runs once per kind of item. */
    private static final Map<String, Item> ITEM_CACHE = new ConcurrentHashMap<>();

    /** The numeric ids 1.8 added. Vanilla's numeric id table ends with 1.7 (1.8 worlds save items by name), but
     *  Hypixel's blobs are numeric throughout, so these go through the fixer by their 1.8 name instead. */
    private static final Map<Integer, String> IDS_1_8 = Map.ofEntries(
            Map.entry(165, "slime"), Map.entry(166, "barrier"), Map.entry(167, "iron_trapdoor"), Map.entry(168, "prismarine"),
            Map.entry(169, "sea_lantern"), Map.entry(179, "red_sandstone"), Map.entry(180, "red_sandstone_stairs"),
            Map.entry(182, "stone_slab2"), Map.entry(183, "spruce_fence_gate"), Map.entry(184, "birch_fence_gate"),
            Map.entry(185, "jungle_fence_gate"), Map.entry(186, "dark_oak_fence_gate"), Map.entry(187, "acacia_fence_gate"),
            Map.entry(188, "spruce_fence"), Map.entry(189, "birch_fence"), Map.entry(190, "jungle_fence"),
            Map.entry(191, "dark_oak_fence"), Map.entry(192, "acacia_fence"), Map.entry(409, "prismarine_shard"),
            Map.entry(410, "prismarine_crystals"), Map.entry(411, "rabbit"), Map.entry(412, "cooked_rabbit"),
            Map.entry(413, "rabbit_stew"), Map.entry(414, "rabbit_foot"), Map.entry(415, "rabbit_hide"),
            Map.entry(416, "armor_stand"), Map.entry(417, "iron_horse_armor"), Map.entry(418, "golden_horse_armor"),
            Map.entry(419, "diamond_horse_armor"), Map.entry(420, "lead"), Map.entry(421, "name_tag"),
            Map.entry(422, "command_block_minecart"), Map.entry(423, "mutton"), Map.entry(424, "cooked_mutton"),
            Map.entry(425, "banner"), Map.entry(427, "spruce_door"), Map.entry(428, "birch_door"),
            Map.entry(429, "jungle_door"), Map.entry(430, "acacia_door"), Map.entry(431, "dark_oak_door"));

    private static final Map<String, ResolvableProfile> PROFILE_CACHE = new ConcurrentHashMap<>();
    private static final TooltipDisplay HIDE_VANILLA_LINES;

    static {
        SequencedSet<DataComponentType<?>> hidden = new LinkedHashSet<>();
        hidden.add(DataComponents.ATTRIBUTE_MODIFIERS);
        hidden.add(DataComponents.DYED_COLOR);
        hidden.add(DataComponents.ENCHANTMENTS);
        hidden.add(DataComponents.STORED_ENCHANTMENTS);
        hidden.add(DataComponents.UNBREAKABLE);
        hidden.add(DataComponents.POTION_CONTENTS);
        HIDE_VANILLA_LINES = new TooltipDisplay(false, hidden);
    }

    private LegacyItems() {
    }

    /** Decodes an API inventory object; slots stay in order (empty slots are {@link ItemStack#EMPTY}).
     *  Returns an empty list for null/unsupported/corrupt data. */
    public static List<ItemStack> decodeInventory(JsonElement element) {
        if (element == null || !element.isJsonObject()) return List.of();
        try {
            JsonObject obj = element.getAsJsonObject();
            if (obj.has("type") && obj.get("type").isJsonPrimitive() && obj.get("type").getAsInt() != 0) return List.of();
            if (!obj.has("data") || !obj.get("data").isJsonPrimitive()) return List.of();
            return decodeBase64(obj.get("data").getAsString());
        } catch (Exception e) {
            // e.g. a non-numeric "type" - one bad blob must not fail the whole profile's decode.
            return List.of();
        }
    }

    /** Largest base64 blob accepted (Hypixel's biggest real blobs are a few hundred KB). */
    private static final int MAX_BASE64_CHARS = 8 * 1024 * 1024;
    /** NBT read quota per blob - bounds a gzip bomb's decompressed size instead of {@code unlimitedHeap()}. */
    private static final long NBT_QUOTA_BYTES = 32L * 1024 * 1024;
    private static final int MAX_PROFILE_CACHE = 4096;

    public static List<ItemStack> decodeBase64(String data) {
        if (data == null || data.isBlank() || data.length() > MAX_BASE64_CHARS) return List.of();
        try {
            byte[] bytes = Base64.getDecoder().decode(data.trim());
            CompoundTag root = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.create(NBT_QUOTA_BYTES));
            ListTag list = root.getListOrEmpty("i");
            List<ItemStack> out = new ArrayList<>(list.size());
            for (int i = 0; i < list.size(); i++) {
                out.add(fromLegacyTag(list.getCompoundOrEmpty(i)));
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    public static ItemStack fromLegacyTag(CompoundTag tag) {
        try {
            if (tag == null || tag.isEmpty()) return ItemStack.EMPTY;
            Item item = resolveItem(tag);
            if (item == Items.AIR) return ItemStack.EMPTY;
            int count = Math.max(1, tag.getByteOr("Count", (byte) 1));
            ItemStack stack = new ItemStack(item, count);
            CompoundTag extra = tag.getCompoundOrEmpty("tag");
            applyTag(stack, extra);
            return rescue(applyModel(stack, tag.getCompoundOrEmpty("components")
                    .getStringOr("minecraft:item_model", extra.getStringOr("ItemModel", ""))));
        } catch (Exception e) {
            return new ItemStack(Items.BARRIER);
        }
    }

    /** Items whose id the decoder could not turn into a look (paper / a skinless head / barrier), by SkyBlock id, for the
     *  decode now running on this thread; {@code null} when nobody is counting. */
    private static final ThreadLocal<Map<String, Integer>> FALLBACKS = new ThreadLocal<>();

    /** Starts counting the items that still fall back on this thread; {@link #endFallbackCount} returns the tally. */
    public static void beginFallbackCount() {
        FALLBACKS.set(new java.util.TreeMap<>());
    }

    public static Map<String, Integer> endFallbackCount() {
        Map<String, Integer> out = FALLBACKS.get();
        FALLBACKS.remove();
        return out == null ? Map.of() : out;
    }

    /**
     * The look Hypixel names for the item ({@code components."minecraft:item_model"}; {@code tag.ItemModel} in older
     * blobs). A vanilla model is the item it names, whatever the 1.8 base was (paper, a head, a spawn egg), unless this
     * version has no such item. One of Hypixel's own renders as missing-texture without its pack, so it becomes the
     * item's pre-pack look from the shared table (the answer Pack Disabler and the Bazaar give), else stays the base.
     */
    private static ItemStack applyModel(ItemStack stack, String model) {
        Identifier id = model.isEmpty() ? null : Identifier.tryParse(model);
        if (id == null) return stack;
        if (!"minecraft".equals(id.getNamespace())) {
            ItemLooks.applyLook(stack, skyblockId(stack));
            return stack;
        }
        Item named = BuiltInRegistries.ITEM.getOptional(id).orElse(Items.AIR);
        return named == Items.AIR || stack.is(named) ? stack : stack.transmuteCopy(named, stack.getCount());
    }

    private static boolean unresolved(ItemStack stack) {
        Item item = stack.getItem();
        if (item == Items.BARRIER) return true;
        return (item == Items.PAPER || (item == Items.PLAYER_HEAD && stack.get(DataComponents.PROFILE) == null))
                && java.util.Objects.equals(stack.get(DataComponents.ITEM_MODEL), item.components().get(DataComponents.ITEM_MODEL));
    }

    /** A stack that decoded to a stand-in (paper: Hypixel's newer items keep a paper base and a pack model) gets the same look
     *  everything else in the mod gives that SkyBlock id: the pre-pack look table, else the item catalog on disk, else the
     *  look-alike of {@link ItemIcons#forId}. What none of them knows stays as it is and is counted. */
    private static ItemStack rescue(ItemStack stack) {
        if (!unresolved(stack)) return stack;
        String id = skyblockId(stack);
        if (!id.isEmpty()) {
            if (ItemLooks.applyLook(stack, id)) return stack;
            ItemStack look = null;
            try {
                var entry = com.killer560.hub.itembrowser.SkyblockItemRepository.findOnDisk(id);
                look = entry == null ? null : com.killer560.hub.itembrowser.SkyblockItemStackFactory.build(entry);
            } catch (Exception ignored) {
                // no catalog: the look-alike below
            }
            if (look == null || unresolved(look)) {
                ItemStack alike = ItemIcons.forId(id);
                look = alike.getItem() == Items.PAPER ? null : alike;
            }
            if (look != null) {
                ItemStack out = look.copy();
                out.setCount(stack.getCount());
                for (DataComponentType<?> type : List.of(DataComponents.CUSTOM_NAME, DataComponents.LORE, DataComponents.CUSTOM_DATA,
                        DataComponents.TOOLTIP_DISPLAY, DataComponents.ENCHANTMENT_GLINT_OVERRIDE)) {
                    carry(stack, out, type);
                }
                return out;
            }
        }
        Map<String, Integer> tally = FALLBACKS.get();
        if (tally != null) {
            tally.merge(id.isEmpty() ? BuiltInRegistries.ITEM.getKey(stack.getItem()).toString() : id, 1, Integer::sum);
        }
        return stack;
    }

    private static <T> void carry(ItemStack from, ItemStack to, DataComponentType<T> type) {
        T value = from.get(type);
        if (value != null) to.set(type, value);
    }

    private static Item resolveItem(CompoundTag tag) {
        int damage = tag.getShortOr("Damage", (short) 0);
        Optional<String> stringId = tag.getString("id");
        if (stringId.isPresent()) {
            Item item = legacyItem(stringId.get(), damage);
            return item == null ? Items.BARRIER : item;
        }
        int numeric = tag.getShort("id").map(Short::intValue).orElseGet(() -> tag.getIntOr("id", 0));
        if (numeric == 0) return Items.AIR;
        String added = IDS_1_8.get(numeric);
        Item item = added != null ? upgrade("minecraft:" + added, 0, damage) : upgrade(null, numeric, damage);
        return item == null ? Items.BARRIER : item;
    }

    /** A 1.8 item name ({@code minecraft:dye}) and damage value (3) -> the modern item (cocoa beans); null if nothing
     *  in this version's registry. */
    public static Item legacyItem(String legacyName, int damage) {
        if (legacyName == null || legacyName.isBlank()) return null;
        return upgrade(legacyName.contains(":") ? legacyName : "minecraft:" + legacyName, 0, damage);
    }

    /**
     * A 1.8 item (its name, else its numeric id) and damage value -> the modern item, through vanilla's own DataFixer
     * chain: the same upgrade a 1.8 world's items get, so the numeric id table, the flattening (dye 3 = cocoa beans,
     * spawn egg 50 = creeper spawn egg) and every later rename (melon_block = melon, snow = snow_block, sign = oak_sign)
     * are vanilla's, not a copy that falls behind. Cached per id and damage; null when this version has no such item.
     */
    private static Item upgrade(String name, int numeric, int damage) {
        String key = (name != null ? name : Integer.toString(numeric)) + '.' + damage;
        Item item = ITEM_CACHE.get(key);
        if (item == null) {
            item = Items.AIR;
            try {
                CompoundTag in = new CompoundTag();
                if (name != null) {
                    in.putString("id", name);
                } else {
                    in.putShort("id", (short) numeric);
                }
                in.putByte("Count", (byte) 1);
                in.putShort("Damage", (short) damage);
                Tag out = DataFixers.getDataFixer().update(References.ITEM_STACK, new Dynamic<>(NbtOps.INSTANCE, in),
                        LEGACY_DATA_VERSION, SharedConstants.getCurrentVersion().dataVersion().version()).getValue();
                Identifier id = out instanceof CompoundTag fixed ? Identifier.tryParse(fixed.getStringOr("id", "")) : null;
                item = id == null ? Items.AIR : BuiltInRegistries.ITEM.getOptional(id).orElse(Items.AIR);
            } catch (Exception ignored) {
                // an id the fixer cannot read: no such item
            }
            if (ITEM_CACHE.size() >= MAX_ITEM_CACHE) {
                ITEM_CACHE.clear();
            }
            ITEM_CACHE.put(key, item);
        }
        return item == Items.AIR ? null : item;
    }

    private static void applyTag(ItemStack stack, CompoundTag tag) {
        if (tag.isEmpty()) return;
        CompoundTag display = tag.getCompoundOrEmpty("display");
        display.getString("Name").ifPresent(name -> stack.set(DataComponents.CUSTOM_NAME, LegacyText.parse(name)));
        ListTag lore = display.getListOrEmpty("Lore");
        if (!lore.isEmpty()) {
            List<Component> lines = new ArrayList<>(lore.size());
            for (int i = 0; i < lore.size(); i++) {
                lines.add(LegacyText.parse(lore.getStringOr(i, "")));
            }
            if (lines.size() > ItemLore.MAX_LINES) {
                lines = new ArrayList<>(lines.subList(0, ItemLore.MAX_LINES));
            }
            stack.set(DataComponents.LORE, new ItemLore(lines, lines));
        }
        display.getInt("color").ifPresent(color -> stack.set(DataComponents.DYED_COLOR, new DyedItemColor(color)));

        if (tag.contains("ench")) {
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }

        tag.getCompound("SkullOwner").ifPresent(owner -> {
            ListTag textures = owner.getCompoundOrEmpty("Properties").getListOrEmpty("textures");
            if (!textures.isEmpty()) {
                textures.getCompoundOrEmpty(0).getString("Value").ifPresent(value ->
                        stack.set(DataComponents.PROFILE, skullProfile(value)));
            }
        });

        tag.getCompound("ExtraAttributes").ifPresent(extra -> stack.set(DataComponents.CUSTOM_DATA, CustomData.of(extra.copy())));

        stack.set(DataComponents.TOOLTIP_DISPLAY, HIDE_VANILLA_LINES);
    }

    /** A resolved profile carrying just the texture blob - same mechanism as
     *  {@code SkyblockItemStackFactory} and item-data-fixer's SkullTextureFixer. */
    public static ResolvableProfile skullProfile(String textureValue) {
        if (PROFILE_CACHE.size() >= MAX_PROFILE_CACHE && !PROFILE_CACHE.containsKey(textureValue)) {
            PROFILE_CACHE.clear();
        }
        return PROFILE_CACHE.computeIfAbsent(textureValue, value -> {
            Multimap<String, Property> backing = LinkedHashMultimap.create();
            backing.put("textures", new Property("textures", value));
            UUID uuid = UUID.nameUUIDFromBytes(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return ResolvableProfile.createResolved(new GameProfile(uuid, "SkyblockItem", new PropertyMap(backing)));
        });
    }

    public static ItemStack skull(String textureValue, Component name) {
        ItemStack stack = new ItemStack(Items.PLAYER_HEAD);
        if (textureValue != null && !textureValue.isEmpty()) {
            stack.set(DataComponents.PROFILE, skullProfile(textureValue));
        }
        if (name != null) {
            stack.set(DataComponents.CUSTOM_NAME, name);
        }
        stack.set(DataComponents.TOOLTIP_DISPLAY, HIDE_VANILLA_LINES);
        return stack;
    }

    /** Skyblock id from custom_data (ExtraAttributes.id), or "" if none. */
    public static String skyblockId(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? "" : data.copyTag().getStringOr("id", "");
    }
}
