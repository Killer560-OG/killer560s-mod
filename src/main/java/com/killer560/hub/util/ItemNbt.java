package com.killer560.hub.util;

import com.killer560.hub.util.mixin.CustomDataTagAccessor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

/**
 * Read access to a stack's {@code CUSTOM_DATA} tag (Hypixel's ExtraAttributes) without the deep copy.
 *
 * <p>{@code CustomData#copyTag()} is the only public reader and copies the whole tree, and Skyblock id reads run for the
 * held item every tick, every menu slot every frame and every arm render. They read one or two keys, so they read the
 * live tag through Armor Recolor's accessor instead.
 *
 * <p><b>The returned tag is the stack's own NBT. Never write to it.</b> A caller that needs to modify or keep the tag
 * must still use {@code copyTag()}.
 */
public final class ItemNbt {

    /** Held items a crouched chest, lever or skull click is proven with on Hypixel: the block takes it, never the item. */
    private static final java.util.Set<String> CROUCH_CLICK_ITEMS = java.util.Set.of("ASPECT_OF_THE_VOID", "ASPECT_OF_THE_END",
            "DUNGEONBREAKER", "HYPERION", "ASTRAEA", "SCYLLA", "VALKYRIE", "NECRON_BLADE");

    public static boolean takesCrouchedClick(net.minecraft.world.item.ItemStack held) {
        String id = skyblockId(held);
        return held.isEmpty() || id != null && CROUCH_CLICK_ITEMS.contains(id);
    }

    private ItemNbt() {
    }

    /** The live tag inside {@code data} (read only, never null for a non-null {@code data}): {@code data.copyTag()}
     *  without the copy, for code that already holds the component. */
    public static CompoundTag view(CustomData data) {
        return ((CustomDataTagAccessor) (Object) data).killer560smod$getTag();
    }

    /** The live CUSTOM_DATA tag of {@code stack} (read only), or null for an empty stack or one without custom data. */
    public static CompoundTag view(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? null : ((CustomDataTagAccessor) (Object) data).killer560smod$getTag();
    }

    /** The Skyblock item id of {@code stack}, or null. */
    public static String skyblockId(ItemStack stack) {
        CompoundTag tag = view(stack);
        return tag == null ? null : tag.getStringOr("id", null);
    }

    /** How many of the Skyblock item {@code id} are in the hotbar and main inventory. */
    public static int count(net.minecraft.world.entity.player.Inventory inv, String id) {
        int total = 0;
        for (int i = 0; i < net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE; i++) {
            ItemStack stack = inv.getItem(i);
            if (id.equals(skyblockId(stack))) {
                total += stack.getCount();
            }
        }
        return total;
    }

    /** The level of a Skyblock enchantment ({@code "piercing"}) on {@code stack}, 0 for none. */
    public static int enchant(ItemStack stack, String id) {
        CompoundTag tag = view(stack);
        return tag == null ? 0 : tag.getCompoundOrEmpty("enchantments").getIntOr(id, 0);
    }

    /** {@code id} without the {@code STARRED_} Hypixel puts in front for a fragged item, which is otherwise the same item. */
    public static String baseId(String id) { return id != null && id.startsWith("STARRED_") ? id.substring(8) : id; }

    /** The {@link #baseId(String) base id} of {@code stack}, or null: compare THIS when the item can be fragged. */
    public static String baseId(ItemStack stack) { return baseId(skyblockId(stack)); }

    /** Whether {@code stack} is a Spirit Leap or an InfiniLeap. */
    public static boolean isLeap(ItemStack stack) {
        String id = skyblockId(stack);
        return "SPIRIT_LEAP".equals(id) || "INFINITE_SPIRIT_LEAP".equals(id);
    }

    /** Formatting-stripped lore lines (empty list if none). */
    public static List<String> lore(ItemStack stack) {
        List<String> out = new ArrayList<>();
        if (stack == null || stack.isEmpty()) {
            return out;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null) {
            return out;
        }
        for (net.minecraft.network.chat.Component line : lore.lines()) {
            String s = net.minecraft.ChatFormatting.stripFormatting(line.getString());
            out.add(s == null ? "" : s);
        }
        return out;
    }

    /** Soulbound or Co-op Soulbound by its own lore ("* Co-op Soulbound *"): it cannot be traded or auctioned. Scans the
     *  lore: callers on a render path cache the answer per stack. */
    public static boolean isSoulbound(ItemStack stack) {
        ItemLore lore = stack == null || stack.isEmpty() ? null : stack.get(DataComponents.LORE);
        if (lore != null) {
            for (net.minecraft.network.chat.Component line : lore.lines()) {
                if (line.getString().contains("Soulbound")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The stack's name without formatting ("" for an empty stack). */
    public static String plainName(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        String s = net.minecraft.ChatFormatting.stripFormatting(stack.getHoverName().getString());
        return s == null ? "" : s;
    }

    /** A pet's name without the star the Pets menu puts before a favorite ("⭐ [Lvl 100] Golden Dragon"). */
    public static String withoutStar(String name) {
        return name.startsWith("⭐") ? name.substring(1).stripLeading() : name;
    }
}
