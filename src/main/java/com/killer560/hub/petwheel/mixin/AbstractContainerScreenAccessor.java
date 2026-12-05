package com.killer560.hub.petwheel.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only accessor for the protected {@code AbstractContainerScreen#hoveredSlot}, used by {@link com.killer560.hub.petwheel.PetWheelEditor}. */
@Mixin(AbstractContainerScreen.class)
public interface AbstractContainerScreenAccessor {

    @Accessor("hoveredSlot")
    Slot killer560smod$getHoveredSlot();
}
