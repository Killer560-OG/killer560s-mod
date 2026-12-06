package com.killer560.hub.util;

import com.killer560.hub.util.mixin.CustomDataTagAccessor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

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
}
