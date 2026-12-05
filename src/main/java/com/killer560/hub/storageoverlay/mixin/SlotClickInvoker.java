package com.killer560.hub.storageoverlay.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes vanilla's protected {@code slotClicked} so a click on the relocated Inventory panel can go to the real slot by
 *  index ({@code Slot.x}/{@code y} are final, so the slot cannot be moved under the mouse). */
@Mixin(AbstractContainerScreen.class)
public interface SlotClickInvoker {

    @Invoker("slotClicked")
    void killer560smod$slotClicked(Slot slot, int slotId, int mouseButton, ContainerInput clickType);
}
