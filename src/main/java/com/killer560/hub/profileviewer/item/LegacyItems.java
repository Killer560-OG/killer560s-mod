package com.killer560.hub.profileviewer.item;

import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Multimap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import com.killer560.hub.packdisabler.ItemLooks;
import com.killer560.hub.util.ModLog;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.item.component.TooltipDisplay;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.SequencedSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hypixel API inventory blobs ({"type":0,"data":"<base64 gzipped NBT>"}) -> modern ItemStacks, mirroring item-data-fixer's
 * LegacyDataFixer: the 1.8 id and Damage resolve through {@link Renames} and the legacy tag fields map onto data components.
 * A blob's item_model component beside the (often paper) 1.8 id is applied by applyModel.
 */
public final class LegacyItems {

    /**
     * {@code legacy_items.properties}: 1.8 number -> 1.8 name, and 1.8 name (or {@code name.damage}, where that is an item
     * of its own now) -> modern name; a name it does not list has kept its name. Vanilla's data fixer knows the same, but
     * building its rules holds up the thread that asks first for half a second and keeps 200 MB until the game closes.
     */
    private static final class Renames {
        private static final Properties TABLE = new Properties();

        static {
            try (InputStream in = LegacyItems.class.getResourceAsStream("/assets/killer560smod/skyblock/legacy_items.properties")) {
                TABLE.load(in);
            } catch (IOException | RuntimeException e) {
                ModLog.get("killer560smod-profileviewer").warn("[Profile Viewer] 1.8 item names unreadable", e);
            }
        }
    }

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

    /** The look Hypixel names for the item ({@code minecraft:item_model}): a vanilla model is that item, else (a pack-only model) the pre-pack look from the shared table, else the base stays. */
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

    /** A stack that decoded to a stand-in (paper) gets the look the rest of the mod gives that SkyBlock id: the pre-pack look table, else the item catalog on disk, else {@link ItemIcons#forId}; what none knows stays and is counted. */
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
        Optional<String> name = tag.getString("id");
        if (name.isEmpty()) {
            int numeric = tag.getShort("id").map(Short::intValue).orElseGet(() -> tag.getIntOr("id", 0));
            if (numeric == 0) return Items.AIR;
            name = Optional.ofNullable(Renames.TABLE.getProperty(Integer.toString(numeric)));
        }
        Item item = legacyItem(name.orElse(null), tag.getShortOr("Damage", (short) 0));
        return item == null ? Items.BARRIER : item;
    }

    /** A 1.8 item name ({@code minecraft:dye}) and damage value (3) -> the modern item (cocoa beans); null if nothing
     *  in this version's registry. */
    public static Item legacyItem(String legacyName, int damage) {
        if (legacyName == null || legacyName.isBlank()) return null;
        String name = legacyName.startsWith("minecraft:") ? legacyName.substring("minecraft:".length()) : legacyName;
        Identifier id = Identifier.tryParse(Renames.TABLE.getProperty(name + '.' + damage, Renames.TABLE.getProperty(name, name)));
        Item item = id == null ? Items.AIR : BuiltInRegistries.ITEM.getOptional(id).orElse(Items.AIR);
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

    /** A resolved profile carrying just the texture blob, as {@code SkyblockItemStackFactory} does. */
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
