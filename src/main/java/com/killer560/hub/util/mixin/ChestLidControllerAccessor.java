package com.killer560.hub.util.mixin;

import net.minecraft.world.level.block.entity.ChestLidController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Which way the server's last block event sent the lid ({@code util/ChestWindows.lidOpen}). */
@Mixin(ChestLidController.class)
public interface ChestLidControllerAccessor {

    @Accessor("shouldBeOpen")
    boolean killer560smod$shouldBeOpen();
}
