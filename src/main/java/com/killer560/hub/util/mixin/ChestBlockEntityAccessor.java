package com.killer560.hub.util.mixin;

import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ChestLidController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The chest's lid ({@code util/ChestWindows.lidOpen}). */
@Mixin(ChestBlockEntity.class)
public interface ChestBlockEntityAccessor {

    @Accessor("chestLidController")
    ChestLidController killer560smod$getLid();
}
