package com.killer560.hub.armourdye.mixin;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes {@code CustomData}'s live backing tag (read-only): its public {@code copyTag()} is a full deep copy, too
 *  heavy for the per-frame armor id read. */
@Mixin(CustomData.class)
public interface CustomDataTagAccessor {

    @Accessor("tag")
    CompoundTag killer560smod$getTag();
}
