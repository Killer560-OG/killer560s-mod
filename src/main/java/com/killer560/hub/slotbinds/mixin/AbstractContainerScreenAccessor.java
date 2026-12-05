package com.killer560.hub.slotbinds.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only accessor for the protected {@code hoveredSlot}, so
 *  {@link com.killer560.hub.slotbinds.SlotBindsFeature} can read which slot the mouse is over. */
@Mixin(AbstractContainerScreen.class)
public interface AbstractContainerScreenAccessor {

    @Accessor("hoveredSlot")
    Slot killer560smod$getHoveredSlot();
}
