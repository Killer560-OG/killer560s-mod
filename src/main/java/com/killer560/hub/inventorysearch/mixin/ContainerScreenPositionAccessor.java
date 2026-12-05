package com.killer560.hub.inventorysearch.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only accessor for the protected {@code AbstractContainerScreen#leftPos}/{@code #topPos}, so
 *  {@link com.killer560.hub.inventorysearch.InventorySearchFeature} can convert a slot's container-relative
 *  x/y into screen coordinates for the highlight box. */
@Mixin(AbstractContainerScreen.class)
public interface ContainerScreenPositionAccessor {

    @Accessor("leftPos")
    int killer560smod$getLeftPos();

    @Accessor("topPos")
    int killer560smod$getTopPos();

    /** Moves a too-tall menu up so no slot sits under the Inventory Search bar (InventorySearchScreenShiftMixin). */
    @Accessor("topPos")
    void killer560smod$setTopPos(int topPos);
}
